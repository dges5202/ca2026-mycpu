// SPDX-License-Identifier: MIT
package ooo.frontend

import chisel3._
import chisel3.util._
import ooo.common.{BlockRam, LineMemPort, LutRam, LutRamWrite, XorRam}
import ooo.config.CoreConfig
import ooo.mem.{CacheFlushPort, MemEntryReq, MemEntryResp}

/** RSD's I-cache (`ICache.sv`): `icacheWays` ways of `icacheBytes / icacheWays` bytes, one memory entry per
  * line (8 bytes, `MemoryAccessController` requires it), not-recently-used replacement, one miss at a time.
  *
  * Timing as RSD. RSD reads the arrays in NextPC and compares the tag in Fetch; here `fetch.req` is looked
  * up when it is made and answered in the same cycle (as [[IdealICache]]), and `Fetch` registers the line:
  * the same cycles. The tags are in LUT RAM, which answers at once; the lines are in block RAM, whose output takes the place
  * of `Fetch`'s line register. A request that misses is not taken, so `Fetch` asks again every cycle, which is RSD's
  * stall. The state machine runs on RSD's own phases (`phase`); a request may hit only if RSD would be in
  * `READ_CACHE` in the next cycle (the Fetch-stage cycle of the request).
  *
  * Miss: RSD sees it in Fetch and asks the memory in the cycle after (`MISS_READ_MEM_REQUEST`), waits for
  * the entry (`MISS_READ_MEM_RECEIVE`), writes the line (`MISS_WRITE_CACHE`) and reads again.
  *
  * Difference: RSD picks the way to evict from the NRU state of the set that NextPC reads in the cycle
  * before the line comes back (usually the missed set, since fetch waits on it); here, of the missed set.
  *
  * Flush (`fence.i`, RSD `ICACHE_PHASE_FLUSH_*`): taken in `READ_CACHE` before a new miss; one cycle to
  * prepare, then one set a cycle is made invalid (with its NRU state), then `complete` until the manager
  * has seen both caches done. `reqAck` is low from a miss or a flush until it ends, as RSD.
  *
  * @param inRange the address is in memory; outside it, a request is answered at once with `fault`
  */
class ICache(serialBits: Int, inRange: UInt => Bool)(implicit c: CoreConfig) extends Module {
  val ways     = c.icacheWays
  val sets     = c.icacheBytes / ways / c.icacheLineBytes
  val offBits  = log2Ceil(c.icacheLineBytes)
  val setBits  = log2Ceil(sets)
  val tagBits  = 32 - setBits - offBits
  require(c.icacheLineBytes == 8, "a line must be one 64-bit memory entry (RSD MemoryAccessController)")
  require(isPow2(ways) && ways >= 1)

  val io = IO(new Bundle {
    val fetch     = Flipped(new LineMemPort(c.icacheLineBytes, c.fetchMaxLines, ways))
    val mem       = Decoupled(new MemEntryReq)
    val memSerial = Input(UInt(serialBits.W)) // serial of a request taken in this cycle
    val memResp   = Flipped(Valid(new MemEntryResp(serialBits)))
    /** Cycles in which a miss started (RSD sees it in Fetch), for the event counters. */
    val missStart = Output(Bool())
    /** A miss is being handled. */
    val missBusy  = Output(Bool())
    val flush     = new CacheFlushPort
  })

  def setOf(a: UInt): UInt = a(setBits + offBits - 1, offBits)
  def tagOf(a: UInt): UInt = a(31, setBits + offBits)

  // RSD NRUAccessStatePath: one bit per way, in LUT RAM (D-137), written by each line that hits, read for the miss
  val nruAddr = Wire(Vec(c.fetchMaxLines, UInt(setBits.W)))
  val nruW    = Wire(Vec(c.fetchMaxLines, Valid(new LutRamWrite(sets, ways))))
  nruW.foreach(_ := DontCare)
  nruW.foreach(_.valid := false.B)
  val nruRef  = RegInit(VecInit(Seq.fill(sets)(0.U(ways.W)))) // for the assertion only

  object Phase extends ChiselEnum {
    val Reset, Read, MissReq, MissRecv, MissWrite, FlushPrepare, FlushProcessing, FlushComplete = Value
  }
  // After a reset, one set a cycle is made invalid before the first fetch (RSD does it while reset is held).
  val phase    = RegInit(Phase.Reset)
  val missSet  = Reg(UInt(setBits.W))
  val missTag  = Reg(UInt(tagBits.W))
  val missReqV = RegInit(false.B) // RSD regMissValid
  val serial   = Reg(UInt(serialBits.W))
  val flushAck = RegInit(false.B) // RSD regFlushReqAck
  val rstIndex = RegInit(0.U(setBits.W))
  val sweep    = phase.isOneOf(Phase.Reset, Phase.FlushProcessing) // makes set `rstIndex` invalid
  io.flush.reqAck   := flushAck
  io.flush.complete := phase === Phase.FlushComplete

  // ---- lookup of the request (RSD: read in NextPC, compared in Fetch) ----
  // As RSD, the tags are compared in the cycle after the request (D-120: comparing them in the cycle of the request put
  // the next-PC choice and the tag read in one path). A request is taken whenever RSD would read; if it misses, `Fetch`
  // learns it in the next cycle (`hit`), finds its buffer empty and asks again, so the cycles are the same as before.
  val req     = io.fetch.req
  val rSet    = setOf(req.bits.addr)
  // Line k of the request, k < `fetchMaxLines`: port k of the block RAMs
  require(c.fetchMaxLines <= 2)
  val lineA   = (0 until c.fetchMaxLines).map(k => req.bits.addr + (k * c.icacheLineBytes).U)
  // the request taken in the last cycle, compared now
  val lastA   = RegNext(req.bits.addr)
  val lastV   = RegNext(req.fire && inRange(req.bits.addr), false.B)
  // the address of each line of that request, kept from the request (its add is already there for the block RAM),
  // so the tag read of a second line does not start behind an adder
  val lastLA  = lastA +: lineA.drop(1).map(a => RegNext(a))
  for (k <- 1 until c.fetchMaxLines) assert(lastLA(k) === lastA + (k * c.icacheLineBytes).U, "I$ line address register")
  val fill    = Wire(Vec(ways, Bool())) // `missTag` and the line from memory go into `missSet`
  // The valid bit is the top bit of the tag memory (as RSD's tag array).
  val tagW    = Wire(new LutRamWrite(sets, tagBits + 1))
  tagW.addr := Mux(sweep, rstIndex, missSet)
  tagW.data := Mux(sweep, 0.U, Cat(1.U(1.W), missTag))
  val hits = VecInit((0 until ways).map { w =>
    val wr = Wire(Valid(new LutRamWrite(sets, tagBits + 1)))
    wr.valid := fill(w) || sweep
    wr.bits  := tagW
    val tags = LutRam(sets, tagBits + 1, lastLA.map(setOf), wr, clock)
    VecInit(lastLA.zip(tags).map { case (a, t) => t === Cat(1.U(1.W), tagOf(a)) })
  })
  val rams = (0 until ways).map { w =>
    val m = Module(new BlockRam(sets, 8))
    m.clock   := clock
    // No request is taken in the cycle of the fill, so port a is free.
    m.a.en    := true.B
    m.a.mask  := Fill(8, fill(w))
    m.a.addr  := Mux(fill(w), missSet, rSet)
    m.a.wdata := io.memResp.bits.data
    m.b.en    := (c.fetchMaxLines > 1).B
    m.b.mask  := 0.U
    m.b.addr  := setOf(lineA.last)
    m.b.wdata := 0.U
    m
  }
  val hitVec  = VecInit(hits.map(_(0)))
  val hitWay  = PriorityEncoder(hitVec)
  val arrHit  = hitVec.asUInt.orR
  // the range check of each address that the request chooses from, then the choice (D-153)
  val early   = io.fetch.early
  assert(PopCount(early.map(_.valid)) === 1.U, "one I$ early address")
  assert(Mux1H(early.map(_.valid), early.map(_.bits)) === req.bits.addr, "I$ early address")
  val outside = if (c.fetchWayCases) Mux1H(early.map(_.valid), early.map(e => !inRange(e.bits))) else !inRange(req.bits.addr)

  // RSD's Fetch stage in this cycle: the request of the last cycle, if it missed.
  val ifMiss   = lastV && !arrHit
  val ifAddr   = lastA
  val newMiss  = phase === Phase.Read && ifMiss && !io.flush.req // a flush request comes first
  io.missStart := newMiss
  io.missBusy  := newMiss || phase.isOneOf(Phase.MissReq, Phase.MissRecv, Phase.MissWrite)
  // RSD's phase in the next cycle, when this request is in Fetch
  val nextRead = (phase === Phase.Read && !newMiss && !io.flush.req) || phase === Phase.MissWrite ||
    (phase === Phase.FlushComplete && io.flush.allDone)

  req.ready := outside || nextRead
  io.fetch.resp.valid      := req.fire
  io.fetch.resp.bits.data  := Mux1H(hitVec, rams.map(_.a.rdata)) // in the next cycle
  io.fetch.resp.bits.fault := outside
  io.fetch.resp.bits.serial := Mux1H(hitVec, rams.map(r => Fetch.serialBits(r.a.rdata, c.wordsPerLine)))
  io.fetch.hit             := !lastV || arrHit
  for (w <- 0 until ways) {
    io.fetch.opts(0)(w).valid := hitVec(w)
    io.fetch.opts(0)(w).bits  := Fetch.serialBits(rams(w).a.rdata, c.wordsPerLine)
  }

  // NRU (RSD UpdateNRUState): set the way's bit; when all would be set, keep only it.
  // Written in the cycle of the compare, the one after the request (D-120). The state is read only for a miss, which
  // evicts cycles later, and by a flush, which clears the sets after that; so the cycles do not change.
  def nruUpdate(s: UInt, w: UInt): UInt = {
    val set = s | UIntToOH(w, ways)
    Mux(set.andR, UIntToOH(w, ways), set)
  }
  val nruRd = XorRam(sets, ways, nruAddr :+ missSet, nruW, clock, Some((sweep, rstIndex)))
  for (k <- 0 to c.fetchMaxLines) {
    val a = if (k < c.fetchMaxLines) nruAddr(k) else missSet
    assert(sweep || nruRd(k) === nruRef(a), "I$ NRU RAM")
  }
  assert(!(sweep && nruW.map(_.valid).reduce(_ || _)), "I$ NRU written while it is cleared")
  nruAddr(0)        := setOf(lastA)
  nruW(0).valid     := lastV && arrHit
  nruW(0).bits.addr := setOf(lastA)
  nruW(0).bits.data := nruUpdate(nruRd(0), hitWay)
  when(lastV && arrHit)(nruRef(setOf(lastA)) := nruUpdate(nruRef(setOf(lastA)), hitWay))

  // ---- the lines after it, for a fetch that crosses (`fetchMaxLines` > 1, not RSD) ----
  // Each one is a second read port, always of another set. It comes along if it hits and the ones before it do;
  // if not, `Fetch` asks for it as the first line of the next request, and only then is it a miss.
  require(c.fetchMaxLines <= sets)
  val offWord = lastA(offBits - 1, 2)
  var before: Bool = lastV && arrHit
  for (k <- 1 until c.fetchMaxLines) {
    val a    = lastLA(k)
    val hitK = VecInit(hits.map(_(k)))
    val need = offWord +& c.fetchWidth.U > (k * c.wordsPerLine).U
    for (w <- 0 until ways) {
      io.fetch.opts(k)(w).valid := before && need && hitK(w) && inRange(a)
      io.fetch.opts(k)(w).bits  := Fetch.serialBits(rams(w).b.rdata, c.wordsPerLine)
    }
    before = before && need && hitK.asUInt.orR && inRange(a)
    io.fetch.more(k - 1)     := before
    io.fetch.moreData(k - 1) := Mux1H(hitK, rams.map(_.b.rdata))
    io.fetch.moreSerial(k - 1) := Mux1H(hitK, rams.map(r => Fetch.serialBits(r.b.rdata, c.wordsPerLine)))
    nruAddr(k)        := setOf(a)
    nruW(k).valid     := before
    nruW(k).bits.addr := setOf(a)
    nruW(k).bits.data := nruUpdate(nruRd(k), PriorityEncoder(hitK))
    when(before)(nruRef(setOf(a)) := nruUpdate(nruRef(setOf(a)), PriorityEncoder(hitK)))
  }

  // ---- miss handling (RSD phases) ----
  io.mem.valid      := missReqV
  io.mem.bits.addr  := Cat(missTag, missSet, 0.U(offBits.W))
  io.mem.bits.write := false.B
  io.mem.bits.data  := 0.U

  val evictOh = { val s = nruRd(c.fetchMaxLines); ((s | (s + 1.U)) ^ s)(ways - 1, 0) } // RSD DecideWayToEvictByNRUState
  fill.foreach(_ := false.B)
  switch(phase) {
    is(Phase.Read) {
      when(io.flush.req) {
        phase    := Phase.FlushPrepare
        flushAck := false.B
      }.elsewhen(newMiss) {
        flushAck := false.B
        phase    := Phase.MissReq
        missReqV := true.B
        missSet  := setOf(ifAddr)
        missTag  := tagOf(ifAddr)
      }
    }
    is(Phase.MissReq) {
      when(io.mem.fire) {
        phase    := Phase.MissRecv
        missReqV := false.B
        serial   := io.memSerial
      }
    }
    is(Phase.MissRecv) {
      when(io.memResp.valid && io.memResp.bits.serial === serial) {
        phase := Phase.MissWrite
        for (w <- 0 until ways) {
          when(evictOh(w)) {
            fill(w) := true.B
          }
        }
      }
    }
    is(Phase.MissWrite) {
      flushAck := true.B
      phase    := Phase.Read
    }
    is(Phase.FlushPrepare) {
      rstIndex := 0.U
      phase    := Phase.FlushProcessing
    }
    is(Phase.Reset) {
      rstIndex := rstIndex + 1.U
      when(rstIndex.andR) {
        flushAck := true.B
        phase    := Phase.Read
      }
    }
    is(Phase.FlushProcessing) {
      nruRef(rstIndex) := 0.U
      rstIndex      := rstIndex + 1.U
      when(rstIndex.andR)(phase := Phase.FlushComplete)
    }
    is(Phase.FlushComplete) {
      when(io.flush.allDone) {
        flushAck := true.B
        phase    := Phase.Read
      }
    }
  }
}
