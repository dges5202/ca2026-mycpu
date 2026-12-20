// SPDX-License-Identifier: MIT
package ooo.mem

import chisel3._
import chisel3.util._
import ooo.common.AgeTag
import ooo.config.CoreConfig

/** RSD's D-cache (`DCache.sv`): `dcacheWays` ways of `dcacheBytes / dcacheWays` bytes, one 64-bit memory
  * entry per line, write-back with dirty bits, tree-LRU replacement, `dcacheMshrs` MSHRs.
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
class DCache(serialBits: Int)(implicit c: CoreConfig) extends Module {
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
  val valid = Seq.fill(ways)(RegInit(VecInit(Seq.fill(sets)(false.B))))
  val dirty = Seq.fill(ways)(RegInit(VecInit(Seq.fill(sets)(false.B))))
  val tags  = Seq.fill(ways)(Reg(Vec(sets, UInt(tagBits.W))))
  val data  = Seq.fill(ways)(Reg(Vec(sets, UInt(64.W))))
  val lru   = RegInit(VecInit(Seq.fill(sets)(0.U(1.W)))) // tree-LRU state: the way used last (RSD TreeLRU_*)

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
  def hasLine(m: Mshr): Bool =
    m.phase.asUInt >= Ph.MissWriteCacheReq.asUInt && m.phase.asUInt <= Ph.Complete.asUInt

  // ---- flush control (RSD DCacheController) ----
  object Fp extends ChiselEnum {
    val Normal, Processing, Complete = Value
  }
  val fPhase        = RegInit(Fp.Normal)
  val flushing      = fPhase === Fp.Processing // RSD dcFlushing
  val mshrFlushDone = WireDefault(false.B)
  io.flush.reqAck   := fPhase === Fp.Normal && mshr.map(_.phase === Ph.Invalid).reduce(_ && _)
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
  val reqs       = Seq(io.load.req.valid && !flushing, io.store.req.valid && !flushing) ++ mshrArrReq
  val grants     = Wire(Vec(reqs.length, Bool()))
  var used       = 0.U(2.W)
  for ((r, i) <- reqs.zipWithIndex) {
    grants(i) := r && used < 2.U
    used = used + grants(i).asUInt
  }
  val loadGrt  = grants(0)
  val storeGrt = grants(1)
  val mshrGrt  = grants.drop(2)

  /** Lookup of one port: (hit, way, data, mshr conflict, mshr id of the conflict, same line, line there). */
  def lookup(a: UInt) = {
    val s       = setOf(a)
    val t       = tagOf(a)
    val conflV  = VecInit(mshr.map(m => m.valid && setOf(m.addr) === s))
    val conflict = conflV.asUInt.orR
    val conflId = PriorityEncoder(conflV)
    val sameLine = conflict && tagOf(mshr(conflId).addr) === t
    val hitV    = VecInit((0 until ways).map(w => valid(w)(s) && tags(w)(s) === t))
    val hit     = hitV.asUInt.orR && !conflict
    (hit, OHToUInt(hitV), Mux1H(hitV, data.map(_(s))), conflict, conflId, sameLine)
  }

  val freeV    = VecInit(mshr.map(!_.valid))
  val alloc    = Wire(Vec(nMshr, Bool()))
  alloc.foreach(_ := false.B)

  // ---- load port ----
  val ld = io.load.req
  val (ldHit, ldWay, ldData, ldConf, ldConfId, ldSame) = lookup(ld.bits.addr)
  val ldMshrRead = ldSame && hasLine(mshr(ldConfId))
  val ldMiss     = ld.valid && loadGrt && !ldHit && !ldConf
  val ldAllocOk  = ldMiss && freeV.asUInt.orR && !killed(ld.bits.robTag)
  val ldAllocId  = PriorityEncoder(freeV)
  io.load.hit     := ld.valid && loadGrt && (ldHit || ldMshrRead)
  io.load.data    := Mux(ldMshrRead, mshr(ldConfId).line, ldData)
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
    io.load.mshrHasLine(m) := hasLine(mshr(m)) && lineAge(m) >= 4.U
  }

  // ---- store port ----
  val st = io.store.req
  val (stHit, stWay, _, stConf0, _, _) = lookup(st.bits.addr)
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
  when(stHitDone) {
    for (w <- 0 until ways) {
      when(stWay === w.U) {
        val s   = setOf(st.bits.addr)
        val old = data(w)(s)
        data(w)(s)  := VecInit((0 until 8).map(b => Mux(st.bits.mask(b), st.bits.data(8 * b + 7, 8 * b), old(8 * b + 7, 8 * b)))).asUInt
        dirty(w)(s) := true.B
      }
    }
  }

  // ---- replacement update (RSD: hit way on a hit, evicted way on a fill; one update per set and cycle) ----
  when(io.load.hit && ldHit)(lru(setOf(ld.bits.addr)) := ldWay)
  when(stHitDone && !(io.load.hit && ldHit && setOf(ld.bits.addr) === setOf(st.bits.addr))) {
    lru(setOf(st.bits.addr)) := stWay
  }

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
          e.tagOut(w)   := tags(w)(s)
          e.validOut(w) := valid(w)(s)
        }
        e.phase := Ph.VictimData
      }
      is(Ph.VictimData) {
        val s     = setOf(e.addr)
        val evict = ~lru(s) // RSD TreeLRU_CalcEvictedWay for 2 ways
        val vV    = e.validOut(evict)
        val vD    = Mux(evict === 1.U, dirty(1)(s), dirty(0)(s))
        e.evictWay    := evict
        e.victimAddr  := lineAddr(e.tagOut(evict), s)
        e.line        := Mux(evict === 1.U, data(1)(s), data(0)(s))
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
          val s = setOf(e.addr)
          for (w <- 0 until ways) {
            when(e.evictWay === w.U) {
              valid(w)(s) := true.B
              tags(w)(s)  := tagOf(e.addr)
              data(w)(s)  := e.line
              dirty(w)(s) := e.byStore
            }
          }
          lru(s)  := e.evictWay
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
        when(mshrGrt(m)) {
          val s = e.flushIndex
          for (w <- 0 until ways) {
            when(e.evictWay === w.U) {
              e.validOut(0) := valid(w)(s)
              e.tagOut(0)   := tags(w)(s)
              e.line        := data(w)(s)
              e.victimDirty := dirty(w)(s)
              valid(w)(s)   := false.B
              dirty(w)(s)   := false.B
            }
          }
          e.phase := Ph.FlushVictimTag
        }
      }
      is(Ph.FlushVictimTag) {
        e.victimAddr := lineAddr(e.tagOut(0), e.flushIndex)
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

/** Load side of [[DCache]], driven by `Lsq` in MT. */
class DCacheLoadPort(idBits: Int, nMshr: Int)(implicit c: CoreConfig) extends Bundle {
  val req = Input(Valid(new Bundle {
    val addr   = UInt(32.W)
    val robTag = UInt(c.robTagBits.W)
  }))
  val hit     = Output(Bool())     // data this cycle (from the array or an MSHR)
  val data    = Output(UInt(64.W)) // the line
  val alloc   = Output(Bool())     // missed and got MSHR `allocId`: wait for it, then free it
  val allocId = Output(UInt(idBits.W))
  val conflict = Output(Bool())    // an MSHR holds the set: wait for MSHR `conflictId`
  val conflictId = Output(UInt(idBits.W))
  val conflictSameLine = Output(Bool()) // ... for the same line: wait until it has the line, else until it is freed
  val full    = Output(Bool())     // missed, no MSHR free: wait until one is
  val mshrValid   = Output(Vec(nMshr, Bool()))
  val mshrHasLine = Output(Vec(nMshr, Bool())) // has had the line for 4 cycles: a waiting load may ask (D-093)
  val release = Input(Valid(UInt(idBits.W))) // the load that got MSHR `bits` got its data
}

/** Store side of [[DCache]]: the committed store at the SQ head, one line-aligned write. */
class DCacheStorePort extends Bundle {
  val req = Input(Valid(new Bundle {
    val addr = UInt(32.W)
    val data = UInt(64.W) // bytes in their place in the line
    val mask = UInt(8.W)
  }))
  val done = Output(Bool()) // written (hit) or merged and filled (miss): the store leaves the SQ
}
