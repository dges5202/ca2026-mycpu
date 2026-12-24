// SPDX-License-Identifier: MIT
package ooo.mem

import chisel3._
import chisel3.util._
import ooo.common.{AgeTag, BlockRam, EarlyRam, LutRam, LutRamWrite, XorRam}
import ooo.config.CoreConfig

/** RSD's D-cache (`DCache.sv`): `dcacheWays` ways of `dcacheBytes / dcacheWays` bytes, one 64-bit memory
  * entry per line, write-back with dirty bits, tree-LRU replacement, `dcacheMshrs` MSHRs.
  *
  * The tags are in LUT RAM, which answers at once; the lines are in block RAM, so a load has its line in the cycle
  * after the lookup (MA).
  *
  * Requests for the arrays come from the load port, the store port and each MSHR, and take the two array
  * ports in that order (RSD `DCacheArrayPortArbiter`, `DCACHE_ARRAY_PORT_NUM` = 2).
  *
  * Timing. RSD sends the address in its ADDR stage (EX) and compares the tag in D$TAG (MT); here a lookup
  * is made and answered in one cycle, which `Lsq` makes in MT, the cycle RSD compares the tag. A set with a
  * valid MSHR never hits (RSD `mshrConflict`); a load to the line of an MSHR that has its data
  * (`MISS_WRITE_CACHE_REQUEST` or later) takes it from the MSHR (RSD `mshrReadHit`).
  *
  * A load that misses gets an MSHR if one is free and its set has none (RSD: also none taken by a port
  * before it in the cycle). The MSHR evicts (victim read, write back if dirty), reads the line, and writes
  * it into the cache. RSD sends the load to its replay queue, which issues it again when the MSHR has the
  * data; here the load waits in the LQ and asks again 4 cycles after the MSHR has the line (D-093: RSD's
  * way back through IS, RR, EX; `mshrHasLine`). The MSHR is freed two
  * cycles after its load got data (RSD frees it in RW), or when its load is flushed.
  *
  * A committed store that misses gets an MSHR that merges its bytes into the fetched line, writes the line
  * dirty, and the store is done (RSD `StoreCommitter` waits for a phase after
  * `MISS_WRITE_CACHE_REQUEST`).
  *
  * Flush (`fence.i`, RSD `DCacheController` and the `MSHR_PHASE_FLUSH_*` phases): taken when no MSHR is
  * busy; loads and stores then get no array port, and MSHR 0 goes through every way of every set: reads it
  * and makes it invalid in one array access, and writes it back if it was valid and dirty. Then `complete`
  * until the manager has seen both caches done.
  *
  * Differences, from asking in one cycle instead of two: an MSHR competes for the array ports with loads
  * and stores of the same cycle, where in RSD with those one cycle younger; an MSHR fill is seen one cycle
  * earlier (but its set gets no hit until the MSHR is freed, on both).
  */
class DCache(serialBits: Int, earlyLoad: Boolean = false)(implicit c: CoreConfig) extends Module {
  val ways    = c.dcacheWays
  val sets    = c.dcacheBytes / ways / c.dcacheLineBytes
  val nMshr   = c.dcacheMshrs
  val offBits = log2Ceil(c.dcacheLineBytes)
  val setBits = log2Ceil(sets)
  val tagBits = 32 - setBits - offBits
  require(c.dcacheLineBytes == 8, "a line must be one 64-bit memory entry (RSD MemoryAccessController)")
  require(ways == 2, "tree-LRU below is written for 2 ways (RsdMatched)")
  val idBits = log2Ceil(nMshr max 2)

  val io = IO(new Bundle {
    val load  = new DCacheLoadPort(idBits, nMshr)
    val store = new DCacheStorePort
    val flushTag = Input(Valid(UInt(c.robTagBits.W)))
    val mem       = Decoupled(new MemEntryReq)
    val memSerial = Input(UInt(serialBits.W)) // serial of a read taken in this cycle
    val memWSerial = Input(UInt(serialBits.W)) // serial of a write taken in this cycle
    val memResp   = Flipped(Valid(new MemEntryResp(serialBits)))
    val memWriteDone = Flipped(Valid(UInt(serialBits.W)))
    /** A load missed and got an MSHR (for the event counters). */
    val missStart = Output(Bool())
    val storeMissStart = Output(Bool())
    val mshrsBusy = Output(Bool())
    val flush     = new CacheFlushPort
  })

  def setOf(a: UInt): UInt = a(setBits + offBits - 1, offBits)
  def tagOf(a: UInt): UInt = a(31, setBits + offBits)
  def lineAddr(tag: UInt, set: UInt): UInt = Cat(tag, set, 0.U(offBits.W))
  def killed(tag: UInt): Bool = io.flushTag.valid && AgeTag.isOlder(io.flushTag.bits, tag, c.robTagBits)

  // ---- arrays ----
  // The dirty bits (one table for each way) and the tree-LRU state (the way used last, RSD TreeLRU_*), in LUT RAM with a
  // bank for each writer (D-137: in flip-flops each was a write decoder and a read multiplexer over every set). They are
  // read by the MSHRs: at the set of each, and at the set that MSHR 0 flushes.
  def bitWrite(en: Bool, set: UInt, value: Bool): Valid[LutRamWrite] = {
    val w = Wire(Valid(new LutRamWrite(sets, 1)))
    w.valid := en; w.bits.addr := set; w.bits.data := value.asUInt
    w
  }
  val dirtyW = Seq.fill(ways)(Wire(Vec(2, Valid(new LutRamWrite(sets, 1))))) // the store, then the fill
  val lruW   = Wire(Vec(3, Valid(new LutRamWrite(sets, 1))))                 // the store, the load, then the fill

  // ---- MSHRs (RSD MissStatusHandlingRegister) ----
  object Ph extends ChiselEnum {
    // in RSD's order: phases from MissWriteCacheReq on have the line
    val Invalid, VictimReq, VictimTag, VictimData, VictimWrite, VictimWriteDone, MissReq, MissRecv, Merge,
        MissWriteCacheReq, Complete, FlushVictimReq, FlushVictimTag, FlushVictimData, FlushVictimWrite,
        FlushVictimWriteDone, FlushCheck = Value
  }
  class Mshr extends Bundle {
    val valid        = Bool()
    val phase        = Ph()
    val addr         = UInt(32.W)
    val line         = UInt(64.W)
    val tagOut       = Vec(ways, UInt(tagBits.W))
    val validOut     = Vec(ways, Bool())
    val evictWay     = UInt(1.W)
    val victimAddr   = UInt(32.W)
    val victimDirty  = Bool()
    val memSerial    = UInt(serialBits.W)
    val memWSerial   = UInt(serialBits.W)
    val canBeInvalid = Bool()
    val allocFlushed = Bool()
    val byStore      = Bool()
    val robTag       = UInt(c.robTagBits.W)
    val stData       = UInt(64.W)
    val stMask       = UInt(8.W)
    val flushIndex   = UInt(setBits.W)
  }
  val mshr = RegInit(VecInit(Seq.fill(nMshr)(0.U.asTypeOf(new Mshr))))
  // The set that each MSHR reads the tags of: its own, or the one it flushes
  val mshrSet = mshr.map(m => Mux(m.phase === Ph.FlushVictimReq, m.flushIndex, setOf(m.addr)))
  // Both MSHRs can write a line in one cycle (two ports), but the tags have one write port. MSHR 1 then writes its tag one
  // cycle later: until the MSHR is free nothing hits in its set, and that takes at least that long.
  require(nMshr == 2)
  val fill     = Wire(Vec(nMshr, Bool())) // the MSHR writes its line
  val fillLate = RegNext(fill(0) && fill(1), false.B)
  val fillId   = !fill(0) || fillLate
  assert(!(fillLate && fill.asUInt.orR))
  val mshrSetOh = mshrSet.map(s => UIntToOH(s, sets))
  // After a reset, one set a cycle is made invalid before the first access (RSD does it while reset is held).
  val rstV   = RegInit(true.B)
  val rstIdx = RegInit(0.U(setBits.W))
  when(rstV) {
    rstIdx := rstIdx + 1.U
    when(rstIdx.andR)(rstV := false.B)
  }
  val flushInv = WireDefault(false.B) // MSHR 0 makes way `evictWay` of set `flushIndex` invalid (never with a fill)
  // The valid bit is the top bit of the tag memory (as RSD's tag array).
  val tags = Seq.tabulate(ways) { w =>
    val wr = Wire(Valid(new LutRamWrite(sets, tagBits + 1)))
    wr.valid     := rstV || flushInv && mshr(0).evictWay === w.U || (fill.asUInt.orR || fillLate) && mshr(fillId).evictWay === w.U
    wr.bits.addr := Mux(rstV, rstIdx, Mux(flushInv, mshr(0).flushIndex, setOf(mshr(fillId).addr)))
    wr.bits.data := Mux(rstV || flushInv, 0.U, Cat(1.U(1.W), tagOf(mshr(fillId).addr)))
    val ref = LutRam(sets, tagBits + 1, Seq(setOf(io.load.req.bits.addr), setOf(io.store.req.bits.addr)) ++ mshrSet, wr, clock)
    // In block RAM, read with the address of the next cycle (`EarlyAddr`). The load reads there only with pickAhead.
    def early(e: EarlyAddr): UInt = {
      val d = EarlyRam(sets, tagBits + 1, e.next.map(setOf), wr, clock)
      Mux(e.pick0, d(0), d(1))
    }
    val ld = if (earlyLoad) early(io.load.early) else ref(0)
    val st = early(io.store.early)
    // An MSHR reads its set in `VictimTag`, a cycle or more after its address is set; MSHR 0 reads the set it flushes
    // in `FlushVictimReq`, which may be the first cycle of that phase: the set of the next cycle is given then.
    val ms = EarlyRam(sets, tagBits + 1, mshr.zipWithIndex.map { case (m, i) =>
      if (i == 0) Mux(m.phase === Ph.FlushCheck, m.flushIndex + (m.evictWay === (ways - 1).U).asUInt,
        Mux(m.phase === Ph.Invalid, 0.U, mshrSet(0)))
      else mshrSet(i)
    }, wr, clock)
    assert(!io.load.req.valid || ld === ref(0), "D$ tag block RAM, load")
    assert(!io.store.req.valid || st === ref(1), "D$ tag block RAM, store")
    for ((m, i) <- mshr.zipWithIndex)
      assert(!(m.phase === Ph.VictimTag || (i == 0).B && m.phase === Ph.FlushVictimReq) || ms(i) === ref(2 + i),
        "D$ tag block RAM, MSHR")
    Seq(ld, st) ++ ms
  }
  def tagAt(w: Int, port: Int): UInt = tags(w)(port)(tagBits - 1, 0)
  def validAt(w: Int, port: Int): Bool = tags(w)(port)(tagBits)
  def hasLine(m: Mshr): Bool =
    m.phase.asUInt >= Ph.MissWriteCacheReq.asUInt && m.phase.asUInt <= Ph.Complete.asUInt

  // ---- flush control (RSD DCacheController) ----
  object Fp extends ChiselEnum {
    val Normal, Processing, Complete = Value
  }
  val fPhase        = RegInit(Fp.Normal)
  val flushing      = fPhase === Fp.Processing // RSD dcFlushing
  val mshrFlushDone = WireDefault(false.B)
  io.flush.reqAck   := fPhase === Fp.Normal && mshr.map(_.phase === Ph.Invalid).reduce(_ && _) && !rstV
  io.flush.complete := fPhase === Fp.Complete
  switch(fPhase) {
    is(Fp.Normal)(when(io.flush.req && io.flush.reqAck)(fPhase := Fp.Processing))
    is(Fp.Processing)(when(mshrFlushDone)(fPhase := Fp.Complete))
    is(Fp.Complete)(when(io.flush.allDone)(fPhase := Fp.Normal))
  }
  assert(!(io.flush.req && io.flush.reqAck && (io.load.req.valid || io.store.req.valid)),
    "a load or store at the D$ when its flush starts")

  // ---- array ports: load, store, then MSHRs ----
  val mshrArrReq = Wire(Vec(nMshr, Bool()))
  val reqs       = Seq(io.load.req.valid && !flushing && !rstV, io.store.req.valid && !flushing && !rstV) ++ mshrArrReq
  val grants     = Wire(Vec(reqs.length, Bool()))
  var used       = 0.U(2.W)
  for ((r, i) <- reqs.zipWithIndex) {
    grants(i) := r && used < 2.U
    used = used + grants(i).asUInt
  }
  val loadGrt  = grants(0)
  val storeGrt = grants(1)
  val mshrGrt  = grants.drop(2)

  // ---- lines: port a for the load and port b for the store; the MSHRs take a port that is not asked for ----
  val mshrOnB = Wire(Vec(nMshr, Bool()))
  mshrOnB(0) := reqs(0)
  mshrOnB(1) := !reqs(1) && !(mshrGrt(0) && mshrOnB(0))
  val stWrite = Wire(Vec(ways, Bool())) // the store hits this way
  val rams = Seq.tabulate(ways) { w =>
    val m = Module(new BlockRam(sets, 8))
    m.clock := clock
    for ((p, onB) <- Seq((m.a, false), (m.b, true))) {
      val byMshr = VecInit((0 until nMshr).map(i => mshrGrt(i) && mshrOnB(i) === onB.B))
      val id     = byMshr(1)
      val own    = if (onB) storeGrt else loadGrt
      assert(PopCount(byMshr) + own.asUInt <= 1.U, "two accesses on one port of the D$ lines")
      p.en    := own || byMshr.asUInt.orR
      p.addr  := Mux(byMshr.asUInt.orR, VecInit(mshrSet)(id), setOf(if (onB) io.store.req.bits.addr else io.load.req.bits.addr))
      p.wdata := Mux(byMshr.asUInt.orR, mshr(id).line, io.store.req.bits.data)
      p.mask  := Mux(byMshr.asUInt.orR, Fill(8, fill(id) && mshr(id).evictWay === w.U),
        if (onB) Mux(stWrite(w), io.store.req.bits.mask, 0.U) else 0.U)
    }
    m
  }
  /** The line of each way that MSHR `m` read in the last cycle. */
  def mshrRead(m: Int): Vec[UInt] = {
    val onB = RegNext(mshrOnB(m))
    VecInit(rams.map(r => Mux(onB, r.b.rdata, r.a.rdata)))
  }

  /** Lookup of one port of the tags: (hit, way, mshr conflict, mshr id of the conflict, same line). */
  def lookup(a: UInt, port: Int) = {
    val s       = setOf(a)
    val t       = tagOf(a)
    val conflV  = VecInit(mshr.map(m => m.valid && setOf(m.addr) === s))
    val conflict = conflV.asUInt.orR
    val conflId = PriorityEncoder(conflV)
    val sameLine = conflict && tagOf(mshr(conflId).addr) === t
    val hitV    = VecInit((0 until ways).map(w => validAt(w, port) && tagAt(w, port) === t))
    val hit     = hitV.asUInt.orR && !conflict
    (hit, OHToUInt(hitV), conflict, conflId, sameLine)
  }

  val freeV    = VecInit(mshr.map(!_.valid))
  val alloc    = Wire(Vec(nMshr, Bool()))
  alloc.foreach(_ := false.B)

  // ---- load port ----
  val ld = io.load.req
  val (ldHit, ldWay, ldConf, ldConfId, ldSame) = lookup(ld.bits.addr, 0)
  val ldMshrRead = ldSame && hasLine(mshr(ldConfId))
  val ldMiss     = ld.valid && loadGrt && !ldHit && !ldConf
  val ldAllocOk  = ldMiss && freeV.asUInt.orR && !killed(ld.bits.robTag)
  val ldAllocId  = PriorityEncoder(freeV)
  io.load.hit     := ld.valid && loadGrt && (ldHit || ldMshrRead)
  // in the next cycle
  io.load.data    := Mux(RegNext(ldMshrRead), RegNext(mshr(ldConfId).line), VecInit(rams.map(_.a.rdata))(RegNext(ldWay)))
  io.load.alloc   := ldAllocOk
  io.load.allocId := ldAllocId
  io.load.conflict   := ld.valid && loadGrt && ldConf && !ldMshrRead
  io.load.conflictId := ldConfId
  io.load.conflictSameLine := ldSame
  io.load.full    := ldMiss && !freeV.asUInt.orR
  io.missStart    := ldAllocOk
  // D-093: a waiting load asks again 4 cycles after its MSHR has the line (RSD: the replay queue issues
  // it then, and it goes through IS, RR, EX to MT again)
  val lineAge = RegInit(VecInit(Seq.fill(nMshr)(0.U(3.W))))
  for (m <- 0 until nMshr) {
    lineAge(m) := Mux(hasLine(mshr(m)), Mux(lineAge(m) === 7.U, 7.U, lineAge(m) + 1.U), 0.U)
    io.load.mshrValid(m)   := mshr(m).valid
    // From the register alone (D-120): an age of 4 or more means the MSHR has had the line for 4 cycles; it can since have
    // gone from `Complete` to `Invalid`, but then it is not valid, and every use is with `mshrValid`.
    io.load.mshrHasLine(m) := lineAge(m)(2)
    // the same a cycle ahead, for a choice made in this cycle for the next one (D-138)
    io.load.mshrHasLineNext(m) := lineAge(m)(2) || lineAge(m) === 3.U && hasLine(mshr(m))
  }

  // ---- store port ----
  val st = io.store.req
  val (stHit, stWay, stConf0, _, _) = lookup(st.bits.addr, 1)
  val stWaitV  = RegInit(false.B) // the store at the port has an MSHR
  val stWaitId = Reg(UInt(idBits.W))
  // RSD: a miss with the same index as a miss of an earlier port in this cycle is busy
  val stConf   = stConf0 || (ldMiss && setOf(ld.bits.addr) === setOf(st.bits.addr))
  val stFree   = VecInit((0 until nMshr).map(m => freeV(m) && !(ldAllocOk && ldAllocId === m.U)))
  val stMiss   = st.valid && !stWaitV && storeGrt && !stHit && !stConf
  val stAllocOk = stMiss && stFree.asUInt.orR
  val stAllocId = PriorityEncoder(stFree)
  io.storeMissStart := stAllocOk
  io.mshrsBusy      := !freeV.asUInt.orR
  val stHitDone = st.valid && !stWaitV && storeGrt && stHit
  val stMshrDone = st.valid && stWaitV && mshr(stWaitId).phase === Ph.Complete
  io.store.done := stHitDone || stMshrDone
  when(stAllocOk) {
    stWaitV  := true.B
    stWaitId := stAllocId
  }
  when(stMshrDone)(stWaitV := false.B)
  for (w <- 0 until ways) {
    stWrite(w) := stHitDone && stWay === w.U
    dirtyW(w)(0) := bitWrite(stWrite(w), setOf(st.bits.addr), true.B)
  }

  // ---- replacement update (RSD: hit way on a hit, evicted way on a fill; one update per set and cycle) ----
  // (the load's write is the later one, so it counts if both are to one set)
  lruW(0) := bitWrite(stHitDone, setOf(st.bits.addr), stWay(0))
  lruW(1) := bitWrite(io.load.hit && ldHit, setOf(ld.bits.addr), ldWay(0))
  // The fill writes the dirty bit and the replacement state along with its tag, MSHR 1 one cycle late if both fill
  // (nothing hits in its set until it is free). An invalid line's dirty bit is never used, so a flush leaves it.
  val fillW     = fill.asUInt.orR || fillLate
  for (w <- 0 until ways)
    dirtyW(w)(1) := bitWrite(fillW && mshr(fillId).evictWay === w.U, setOf(mshr(fillId).addr), mshr(fillId).byStore)
  lruW(2) := bitWrite(fillW, setOf(mshr(fillId).addr), mshr(fillId).evictWay(0))
  // (after a reset every entry is cleared with the tags; nothing else writes then)
  private val mshrRd = mshr.map(m => setOf(m.addr)) :+ mshr(0).flushIndex
  private val dirtyRd = (0 until ways).map(w => XorRam(sets, 1, mshrRd, dirtyW(w), clock, Some((rstV, rstIdx))).map(_.asBool))
  private val lruRd   = XorRam(sets, 1, mshrRd.take(nMshr), lruW, clock, Some((rstV, rstIdx))).map(_.asBool)

  // ---- memory requests: the first MSHR that asks (RSD DCacheMemoryReqPortArbiter) ----
  val memReqV = Wire(Vec(nMshr, Bool()))
  val memSel  = PriorityEncoder(memReqV)
  val memW    = Wire(Vec(nMshr, Bool()))
  val memA    = Wire(Vec(nMshr, UInt(32.W)))
  io.mem.valid      := memReqV.asUInt.orR
  io.mem.bits.write := memW(memSel)
  io.mem.bits.addr  := memA(memSel)
  io.mem.bits.data  := mshr(memSel).line
  val memAck = VecInit((0 until nMshr).map(m => io.mem.fire && memSel === m.U))

  // ---- release by the load: two cycles after it got data (RSD MemoryRegisterWriteStage) ----
  val relNow  = Wire(Valid(UInt(idBits.W)))
  relNow.valid := io.load.release.valid
  relNow.bits  := io.load.release.bits
  val rel = ShiftRegister(relNow, 2, 0.U.asTypeOf(relNow), true.B)

  for (m <- 0 until nMshr) {
    val e = mshr(m)
    val lineIn = mshrRead(m)
    fill(m)       := false.B
    mshrArrReq(m) := false.B
    memReqV(m)    := false.B
    memW(m)       := false.B
    memA(m)       := e.victimAddr

    when(rel.valid && rel.bits === m.U)(e.canBeInvalid := true.B)
    when(e.valid && !e.byStore && killed(e.robTag)) {
      e.allocFlushed := true.B
      e.canBeInvalid := true.B
    }

    switch(e.phase) {
      is(Ph.Invalid) {
        val byLoad  = ldAllocOk && ldAllocId === m.U
        val byStore = stAllocOk && stAllocId === m.U
        when(byLoad || byStore) {
          alloc(m)       := true.B
          e.valid        := true.B
          e.phase        := Ph.VictimReq
          e.addr         := Mux(byLoad, ld.bits.addr, st.bits.addr)
          e.canBeInvalid := false.B
          e.allocFlushed := false.B
          e.byStore      := byStore
          e.robTag       := ld.bits.robTag
          e.stData       := st.bits.data
          e.stMask       := st.bits.mask
          e.victimDirty  := false.B
        }.elsewhen(flushing && (m == 0).B) {
          // MSHR 0 flushes the cache
          e.valid        := true.B
          e.addr         := 0.U
          e.flushIndex   := 0.U
          e.evictWay     := 0.U
          e.victimDirty  := false.B
          e.canBeInvalid := false.B
          e.allocFlushed := false.B
          e.byStore      := false.B
          e.phase        := Ph.FlushVictimReq
        }
      }
      is(Ph.VictimReq) {
        mshrArrReq(m) := true.B
        when(mshrGrt(m)) {
          e.phase := Ph.VictimTag
        }.elsewhen(e.allocFlushed) {
          e.phase := Ph.Complete
        }
      }
      is(Ph.VictimTag) {
        val s = setOf(e.addr)
        for (w <- 0 until ways) {
          e.tagOut(w)   := tagAt(w, 2 + m)
          e.validOut(w) := validAt(w, 2 + m)
        }
        e.line  := lineIn(!lruRd(m)) // the way evicted below; nothing hits in the set, so it stays the same
        e.phase := Ph.VictimData
      }
      is(Ph.VictimData) {
        val s     = setOf(e.addr)
        val evict = (!lruRd(m)).asUInt // RSD TreeLRU_CalcEvictedWay for 2 ways
        val vV    = e.validOut(evict)
        val vD    = Mux(evict === 1.U, dirtyRd(1)(m), dirtyRd(0)(m))
        e.evictWay    := evict
        e.victimAddr  := lineAddr(e.tagOut(evict), s)
        e.victimDirty := vV && vD
        e.phase       := Mux(vV && vD, Ph.VictimWrite, Ph.MissReq)
      }
      is(Ph.VictimWrite) {
        memReqV(m) := true.B
        memW(m)    := true.B
        memA(m)    := e.victimAddr
        when(memAck(m)) {
          e.memWSerial := io.memWSerial
          e.phase      := Ph.VictimWriteDone
        }
      }
      is(Ph.VictimWriteDone) {
        when(io.memWriteDone.valid && io.memWriteDone.bits === e.memWSerial) {
          e.phase := Ph.MissReq
        }
      }
      is(Ph.MissReq) {
        memReqV(m) := true.B
        memA(m)    := Cat(e.addr(31, offBits), 0.U(offBits.W))
        when(memAck(m)) {
          e.memSerial := io.memSerial
          e.phase     := Ph.MissRecv
        }
      }
      is(Ph.MissRecv) {
        when(io.memResp.valid && io.memResp.bits.serial === e.memSerial) {
          e.line  := io.memResp.bits.data
          e.phase := Mux(e.byStore, Ph.Merge, Ph.MissWriteCacheReq)
        }
      }
      is(Ph.Merge) {
        e.line  := VecInit((0 until 8).map(b => Mux(e.stMask(b), e.stData(8 * b + 7, 8 * b), e.line(8 * b + 7, 8 * b)))).asUInt
        e.phase := Ph.MissWriteCacheReq
      }
      is(Ph.MissWriteCacheReq) {
        mshrArrReq(m) := true.B
        when(mshrGrt(m)) {
          fill(m) := true.B
          e.phase := Ph.Complete
        }.elsewhen(e.allocFlushed) {
          e.phase := Ph.Complete
        }
      }
      is(Ph.Complete) {
        when(e.canBeInvalid || e.byStore) {
          e.valid := false.B
          e.phase := Ph.Invalid
        }
      }
      // ---- flush: one way of one set per round ----
      is(Ph.FlushVictimReq) {
        // one array access reads the way and makes it invalid and clean
        mshrArrReq(m) := true.B
        when(mshrGrt(m) && (m == 0).B) { // only MSHR 0 flushes
          val s = e.flushIndex
          for (w <- 0 until ways) {
            when(e.evictWay === w.U) {
              e.validOut(0) := validAt(w, 2 + m)
              e.tagOut(0)   := tagAt(w, 2 + m)
              e.victimDirty := dirtyRd(w)(nMshr) // at the set that MSHR 0 flushes
            }
          }
          flushInv := true.B
          e.phase := Ph.FlushVictimTag
        }
      }
      is(Ph.FlushVictimTag) {
        e.victimAddr := lineAddr(e.tagOut(0), e.flushIndex)
        e.line       := lineIn(e.evictWay)
        e.phase      := Mux(e.validOut(0), Ph.FlushVictimData, Ph.FlushCheck)
      }
      is(Ph.FlushVictimData) {
        e.phase := Mux(e.victimDirty, Ph.FlushVictimWrite, Ph.FlushCheck)
      }
      is(Ph.FlushVictimWrite) {
        memReqV(m) := true.B
        memW(m)    := true.B
        memA(m)    := e.victimAddr
        when(memAck(m)) {
          e.memWSerial := io.memWSerial
          e.phase      := Ph.FlushVictimWriteDone
        }
      }
      is(Ph.FlushVictimWriteDone) {
        when(io.memWriteDone.valid && io.memWriteDone.bits === e.memWSerial) {
          e.phase := Ph.FlushCheck
        }
      }
      is(Ph.FlushCheck) {
        val last = e.flushIndex.andR && e.evictWay === (ways - 1).U
        e.victimDirty := false.B
        when(last) {
          mshrFlushDone := true.B
          e.flushIndex  := 0.U
          e.evictWay    := 0.U
          e.valid       := false.B
          e.phase       := Ph.Invalid
        }.otherwise {
          e.flushIndex := Mux(e.evictWay === (ways - 1).U, e.flushIndex + 1.U, e.flushIndex)
          e.evictWay   := Mux(e.evictWay === (ways - 1).U, 0.U, e.evictWay + 1.U)
          e.phase      := Ph.FlushVictimReq
        }
      }
    }
  }
}

/** The address that a D$ port asks with in the next cycle, for the tags in block RAM: one of two, and in that cycle
  * `pick0` says which (`next(0)` when set).
  */
class EarlyAddr extends Bundle {
  val next  = Vec(2, UInt(32.W))
  val pick0 = Bool()
}

/** Load side of [[DCache]], driven by `Lsq` in MT. */
class DCacheLoadPort(idBits: Int, nMshr: Int)(implicit c: CoreConfig) extends Bundle {
  val req = Input(Valid(new Bundle {
    val addr   = UInt(32.W)
    val robTag = UInt(c.robTagBits.W)
  }))
  val early   = Input(new EarlyAddr) // with pickAhead
  val hit     = Output(Bool())     // the array or an MSHR has it
  val data    = Output(UInt(64.W)) // the line, in the cycle after `hit`
  val alloc   = Output(Bool())     // missed and got MSHR `allocId`: wait for it, then free it
  val allocId = Output(UInt(idBits.W))
  val conflict = Output(Bool())    // an MSHR holds the set: wait for MSHR `conflictId`
  val conflictId = Output(UInt(idBits.W))
  val conflictSameLine = Output(Bool()) // ... for the same line: wait until it has the line, else until it is freed
  val full    = Output(Bool())     // missed, no MSHR free: wait until one is
  val mshrValid   = Output(Vec(nMshr, Bool()))
  val mshrHasLine = Output(Vec(nMshr, Bool())) // has had the line for 4 cycles: a waiting load may ask (D-093)
  val mshrHasLineNext = Output(Vec(nMshr, Bool())) // `mshrHasLine` of the next cycle
  val release = Input(Valid(UInt(idBits.W))) // the load that got MSHR `bits` got its data
}

/** Store side of [[DCache]]: the committed store at the SQ head, one line-aligned write. */
class DCacheStorePort extends Bundle {
  val req = Input(Valid(new Bundle {
    val addr = UInt(32.W)
    val data = UInt(64.W) // bytes in their place in the line
    val mask = UInt(8.W)
  }))
  val early = Input(new EarlyAddr)
  val done = Output(Bool()) // written (hit) or merged and filled (miss): the store leaves the SQ
}
