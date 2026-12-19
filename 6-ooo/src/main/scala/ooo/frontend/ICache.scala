// SPDX-License-Identifier: MIT
package ooo.frontend

import chisel3._
import chisel3.util._
import ooo.common.LineMemPort
import ooo.config.CoreConfig
import ooo.mem.{CacheFlushPort, MemEntryReq, MemEntryResp}

/** RSD's I-cache (`ICache.sv`): `icacheWays` ways of `icacheBytes / icacheWays` bytes, one memory entry per
  * line (8 bytes, `MemoryAccessController` requires it), not-recently-used replacement, one miss at a time.
  *
  * Timing as RSD. RSD reads the arrays in NextPC and compares the tag in Fetch; here `fetch.req` is looked
  * up when it is made and answered in the same cycle (as [[IdealICache]]), and `Fetch` registers the line:
  * the same cycles. A request that misses is not taken, so `Fetch` asks again every cycle, which is RSD's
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
    val fetch     = Flipped(new LineMemPort(c.icacheLineBytes, c.fetchMaxLines))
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

  class Way extends Bundle {
    val valid = Bool()
    val tag   = UInt(tagBits.W)
    val data  = UInt(64.W)
  }
  val arr = Seq.fill(ways)(RegInit(VecInit(Seq.fill(sets)(0.U.asTypeOf(new Way)))))
  val nru = RegInit(VecInit(Seq.fill(sets)(0.U(ways.W)))) // RSD NRUAccessStatePath: one bit per way

  object Phase extends ChiselEnum {
    val Read, MissReq, MissRecv, MissWrite, FlushPrepare, FlushProcessing, FlushComplete = Value
  }
  val phase    = RegInit(Phase.Read)
  val missSet  = Reg(UInt(setBits.W))
  val missTag  = Reg(UInt(tagBits.W))
  val missReqV = RegInit(false.B) // RSD regMissValid
  val serial   = Reg(UInt(serialBits.W))
  val flushAck = RegInit(true.B) // RSD regFlushReqAck
  val rstIndex = Reg(UInt(setBits.W))
  io.flush.reqAck   := flushAck
  io.flush.complete := phase === Phase.FlushComplete

  // ---- lookup of the request (RSD: read in NextPC, compared in Fetch) ----
  val req     = io.fetch.req
  val rSet    = setOf(req.bits.addr)
  val rTag    = tagOf(req.bits.addr)
  val hitVec  = VecInit(arr.map(a => a(rSet).valid && a(rSet).tag === rTag))
  val hitWay  = PriorityEncoder(hitVec)
  val arrHit  = hitVec.asUInt.orR
  val outside = !inRange(req.bits.addr)

  // RSD's Fetch stage in this cycle: the request of the last cycle, if it was not taken.
  val ifMiss   = RegNext(req.valid && !req.ready && !outside, false.B)
  val ifAddr   = RegNext(req.bits.addr)
  val newMiss  = phase === Phase.Read && ifMiss && !io.flush.req // a flush request comes first
  io.missStart := newMiss
  io.missBusy  := newMiss || phase.isOneOf(Phase.MissReq, Phase.MissRecv, Phase.MissWrite)
  // RSD's phase in the next cycle, when this request is in Fetch
  val nextRead = (phase === Phase.Read && !newMiss && !io.flush.req) || phase === Phase.MissWrite ||
    (phase === Phase.FlushComplete && io.flush.allDone)

  req.ready := outside || (arrHit && nextRead)
  io.fetch.resp.valid      := req.fire
  io.fetch.resp.bits.data  := Mux1H(hitVec, arr.map(_(rSet).data))
  io.fetch.resp.bits.fault := outside

  // NRU (RSD UpdateNRUState): set the way's bit; when all would be set, keep only it.
  def nruUpdate(s: UInt, w: UInt): UInt = {
    val set = s | UIntToOH(w, ways)
    Mux(set.andR, UIntToOH(w, ways), set)
  }
  when(req.fire && !outside) {
    nru(rSet) := nruUpdate(nru(rSet), hitWay)
  }

  // ---- the lines after it, for a fetch that crosses (`fetchMaxLines` > 1, not RSD) ----
  // Each one is a second read port, always of another set. It comes along if it hits and the ones before it do;
  // if not, `Fetch` asks for it as the first line of the next request, and only then is it a miss.
  require(c.fetchMaxLines <= sets)
  val offWord = req.bits.addr(offBits - 1, 2)
  var before: Bool = !outside && arrHit
  for (k <- 1 until c.fetchMaxLines) {
    val a    = req.bits.addr + (k * c.icacheLineBytes).U
    val hits = VecInit(arr.map(w => w(setOf(a)).valid && w(setOf(a)).tag === tagOf(a)))
    val need = offWord +& c.fetchWidth.U > (k * c.wordsPerLine).U
    before = before && need && hits.asUInt.orR && inRange(a)
    io.fetch.more(k - 1)     := before
    io.fetch.moreData(k - 1) := Mux1H(hits, arr.map(_(setOf(a)).data))
    when(req.fire && before) {
      nru(setOf(a)) := nruUpdate(nru(setOf(a)), PriorityEncoder(hits))
    }
  }

  // ---- miss handling (RSD phases) ----
  io.mem.valid      := missReqV
  io.mem.bits.addr  := Cat(missTag, missSet, 0.U(offBits.W))
  io.mem.bits.write := false.B
  io.mem.bits.data  := 0.U

  val evictOh = { val s = nru(missSet); ((s | (s + 1.U)) ^ s)(ways - 1, 0) } // RSD DecideWayToEvictByNRUState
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
            arr(w)(missSet).valid := true.B
            arr(w)(missSet).tag   := missTag
            arr(w)(missSet).data  := io.memResp.bits.data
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
    is(Phase.FlushProcessing) {
      arr.foreach(_(rstIndex).valid := false.B)
      nru(rstIndex) := 0.U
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
