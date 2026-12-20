// SPDX-License-Identifier: MIT
package ooo.mem

import chisel3._
import chisel3.util._
import ooo.common.{AgeTag, CommitRecord, RasSnapshot}
import ooo.config.CoreConfig

class SqEntry(implicit c: CoreConfig) extends Bundle {
  val valid     = Bool()
  val robTag    = UInt(c.robTagBits.W)
  val addrValid = Bool()
  val addr      = UInt(32.W)
  val data      = UInt(32.W)
  val size      = UInt(2.W) // 0=B, 1=H, 2=W
  val committed = Bool()
}

class LqEntry(implicit c: CoreConfig) extends Bundle {
  val valid     = Bool() // allocated at dispatch, freed at commit or flush
  val robTag    = UInt(c.robTagBits.W)
  val addrValid = Bool() // address computed (load issued)
  val done      = Bool() // data returned; kept for ordering-violation checks
  val mdpWait   = Bool()
  val prd       = UInt(c.prfIdxBits.W)
  val hasRd     = Bool()
  val addr      = UInt(32.W)
  val size      = UInt(2.W)
  val unsigned  = Bool()
  val pc        = UInt(32.W)
  val ghSnap    = UInt(c.historyBits.W)
  val rasSnap   = new RasSnapshot
  val serial    = Bool() // renamed serialized after a refetch: may access a device (D-092)
  // D$ (M5): MSHR this load got on a miss (freed when it gets data), and what it waits for
  val own       = Bool()
  val ownId     = UInt(log2Ceil(c.dcacheMshrs max 2).W)
  val wConf     = Bool() // its set has an MSHR: wait for MSHR wConfId (to have the line, if wConfLine; else to be freed)
  val wConfId   = UInt(log2Ceil(c.dcacheMshrs max 2).W)
  val wConfLine = Bool()
  val wFull     = Bool() // missed with every MSHR taken: wait until one is free
}

class StoreExecReq(implicit c: CoreConfig) extends Bundle {
  val robTag = UInt(c.robTagBits.W)
  val addr   = UInt(32.W)
  val data   = UInt(32.W)
  val size   = UInt(2.W)
}

class LoadExecReq(implicit c: CoreConfig) extends Bundle {
  val robTag   = UInt(c.robTagBits.W)
  val prd      = UInt(c.prfIdxBits.W)
  val hasRd    = Bool()
  val addr     = UInt(32.W)
  val size     = UInt(2.W)
  val unsigned = Bool()
  val mdpWait  = Bool()
  val pc       = UInt(32.W)
  val ghSnap   = UInt(c.historyBits.W)
  val rasSnap  = new RasSnapshot
  val serial   = Bool()
}

class LoadResp(implicit c: CoreConfig) extends Bundle {
  val robTag = UInt(c.robTagBits.W)
  val prd    = UInt(c.prfIdxBits.W)
  val hasRd  = Bool()
}

/** Oldest load that read memory before an older store to an overlapping address (D-015). */
class LsqViolation(implicit c: CoreConfig) extends Bundle {
  val robTag  = UInt(c.robTagBits.W)
  val pc      = UInt(32.W)
  val ghSnap  = UInt(c.historyBits.W)
  val rasSnap = new RasSnapshot
}

/** Same-cycle peek of a committed store's mem payload (for commitTrace). */
class CommitStorePeek extends Bundle {
  val addr  = UInt(32.W)
  val data  = UInt(32.W)
  val bytes = UInt(3.W)
}

/** Parameterized Load/Store Queue: byte-wise store-to-load forwarding (including partial overlap),
  * in-order store drain after commit, loads that may run ahead of unknown older store addresses
  * unless the dependence predictor says wait, and ordering-violation detection (D-015).
  *
  * `storeExec` / `loadExec` are the EX stage (address ready). Stores apply to the SQ, and loads start
  * their read, in the next cycle (MT, where RSD detects ordering violations). Ops with an invalid
  * operand never reach the LSQ, so nothing here has to be undone on a replay (ADR-0006).
  */
object Lsq {
  /** Drive the D$ inputs of an `Lsq` without a D$ (called in the parent). */
  def tieOffDCache(l: Lsq): Unit = {
    val d = l.io.dcLoad
    d.hit              := false.B
    d.data             := 0.U
    d.alloc            := false.B
    d.allocId          := 0.U
    d.conflict         := false.B
    d.conflictId       := 0.U
    d.conflictSameLine := false.B
    d.full             := false.B
    d.mshrValid.foreach(_ := false.B)
    d.mshrHasLine.foreach(_ := false.B)
    l.io.dcStore.done  := false.B
  }
}

class Lsq(dcache: Boolean = false)(implicit c: CoreConfig) extends Module {
  require(isPow2(c.sqEntries) && isPow2(c.lqEntries))
  val sqIdxBits = log2Ceil(c.sqEntries)
  val lqIdxBits = log2Ceil(c.lqEntries)
  val mshrIdBits = log2Ceil(c.dcacheMshrs max 2)

  val io = IO(new Bundle {
    val storeEnq    = Input(Vec(c.renameWidth, Valid(UInt(c.robTagBits.W))))
    val sqReady     = Output(Bool())
    val sqEmpty     = Output(Bool()) // no store, committed or not (D-090)
    val loadEnq     = Input(Vec(c.renameWidth, Valid(UInt(c.robTagBits.W))))
    val lqReady     = Output(Bool())
    val storeExec   = Input(Vec(c.storeIssueWidth, Valid(new StoreExecReq)))
    val storeDone   = Output(Vec(c.storeIssueWidth, Valid(UInt(c.robTagBits.W))))
    val loadExec    = Input(Vec(c.loadIssueWidth, Valid(new LoadExecReq)))
    /** A CSR op is in MT on the load pipe: return no load this cycle (register-driven). A read that
      * ends in this cycle is not taken, and its load reads again. */
    val respHold    = Input(Bool())
    val loadResp    = Output(Valid(new LoadResp))
    val loadData    = Output(UInt(32.W)) // the data of the load that `loadResp` returned in the last cycle
    val violation   = Output(Valid(new LsqViolation))
    val commit      = Input(Vec(c.commitWidth, Valid(new CommitRecord)))
    val commitStore = Output(Vec(c.commitWidth, Valid(new CommitStorePeek)))
    val flushTag    = Input(Valid(UInt(c.robTagBits.W)))
    val dmemRead    = Flipped(new DMemReadPort)
    val dmemWrite   = Flipped(new DMemWritePort)
    /** With `dcache`: the D$ instead of `dmemRead` / `dmemWrite`. */
    val dcLoad      = Flipped(new DCacheLoadPort(mshrIdBits, c.dcacheMshrs))
    val dcStore     = Flipped(new DCacheStorePort)
    /** Device accesses (UART, CLINT, SimCtrl): never speculative, in program order (spec "Devices"). */
    val dev         = new DevPort
    val robHeadTag  = Input(UInt(c.robTagBits.W))
    /** History and RAS snapshot of the load at the ROB head, for a device-load refetch (D-092). */
    val headGh      = Output(UInt(c.historyBits.W))
    val headRas     = Output(new RasSnapshot)
    /** For the cycle accounting: the load at the ROB head missed the D$ / is a device load, and has no data yet. */
    val headMiss    = Output(Bool())
    val headDev     = Output(Bool())
    val lqFull      = Output(Bool())
    /** A load got all its bytes from the SQ. */
    val forwarded   = Output(Bool())
    /** The load with tag `askTag` has no data yet because of a D$ miss (its own, or it waits for an MSHR). */
    val askTag      = Input(UInt(c.robTagBits.W))
    val askMissed   = Output(Bool())
    val sqFull      = Output(Bool())
  })

  def killedNow(tag: UInt): Bool =
    io.flushTag.valid && AgeTag.isOlder(io.flushTag.bits, tag, c.robTagBits)

  def nBytes(size: UInt): UInt = MuxLookup(size, 1.U(3.W))(Seq(0.U -> 1.U, 1.U -> 2.U, 2.U -> 4.U))

  // ---- Store Queue (circular FIFO) ----
  val sq     = RegInit(VecInit(Seq.fill(c.sqEntries)(0.U.asTypeOf(new SqEntry))))
  val sqHead = RegInit(0.U(sqIdxBits.W))
  val sqTail = RegInit(0.U(sqIdxBits.W))

  val sqCount = PopCount(VecInit(sq.map(_.valid)).asUInt)
  io.sqReady := (sqCount <= (c.sqEntries - c.renameWidth).U) && !io.flushTag.valid
  io.sqEmpty := sqCount === 0.U

  var sTail = sqTail
  for (i <- 0 until c.renameWidth) {
    val doEnq = io.storeEnq(i).valid && io.sqReady
    when(doEnq) {
      val e = Wire(new SqEntry)
      e := 0.U.asTypeOf(new SqEntry)
      e.valid  := true.B
      e.robTag := io.storeEnq(i).bits
      sq(sTail) := e
    }
    sTail = Mux(doEnq, sTail + 1.U, sTail)
  }
  sqTail := sTail

  // The entry of a store that has not committed. A committed store can wait for the D$ until the ROB has gone round twice
  // and its tag belongs to a younger instruction, so a committed entry must not match.
  private def isStoreOf(e: SqEntry, tag: UInt): Bool = e.valid && !e.committed && e.robTag === tag

  // EX -> MT stage register; the store applies to the SQ in MT.
  val stg  = Reg(Vec(c.storeIssueWidth, new StoreExecReq))
  val stgV = RegInit(VecInit(Seq.fill(c.storeIssueWidth)(false.B)))
  for (p <- 0 until c.storeIssueWidth) {
    stg(p)  := io.storeExec(p).bits
    stgV(p) := io.storeExec(p).valid && !killedNow(io.storeExec(p).bits.robTag)
  }
  val applyV = VecInit((0 until c.storeIssueWidth).map { p =>
    stgV(p) && !killedNow(stg(p).robTag)
  })
  for (p <- 0 until c.storeIssueWidth) {
    io.storeDone(p).valid := applyV(p)
    io.storeDone(p).bits  := stg(p).robTag
    when(applyV(p)) {
      for (i <- 0 until c.sqEntries) {
        when(isStoreOf(sq(i), stg(p).robTag)) {
          sq(i).addrValid := true.B
          sq(i).addr      := stg(p).addr
          sq(i).data      := stg(p).data
          sq(i).size      := stg(p).size
        }
      }
    }
  }

  for (s <- 0 until c.commitWidth) {
    val cm = io.commit(s)
    val hit = Wire(Vec(c.sqEntries, Bool()))
    val hitAddr = Wire(Vec(c.sqEntries, UInt(32.W)))
    val hitData = Wire(Vec(c.sqEntries, UInt(32.W)))
    val hitBytes = Wire(Vec(c.sqEntries, UInt(3.W)))
    for (i <- 0 until c.sqEntries) {
      val matchTag = isStoreOf(sq(i), cm.bits.robTag) && sq(i).addrValid
      hit(i) := matchTag
      hitAddr(i) := sq(i).addr
      hitData(i) := sq(i).data
      hitBytes(i) := nBytes(sq(i).size)
    }
    val anyHit = hit.asUInt.orR
    io.commitStore(s).valid      := cm.valid && anyHit
    io.commitStore(s).bits.addr  := Mux1H(hit, hitAddr)
    io.commitStore(s).bits.data  := Mux1H(hit, hitData)
    io.commitStore(s).bits.bytes := Mux1H(hit, hitBytes)

    when(cm.valid) {
      for (i <- 0 until c.sqEntries) {
        when(isStoreOf(sq(i), cm.bits.robTag)) {
          sq(i).committed := true.B
        }
      }
    }
  }

  val headStore = sq(sqHead)
  val headDev   = DevPort.isDevice(headStore.addr)
  // A committed store to a device goes out on the device port, and waits there until it is taken.
  val drainV    = headStore.valid && headStore.committed && headStore.addrValid
  val drainDevV = drainV && headDev
  val doDrain   = drainV && Mux(headDev, io.dev.req.ready, if (dcache) io.dcStore.done else true.B)
  io.dmemWrite.en   := doDrain && !headDev && (!dcache).B
  // D$: the store at the head asks until it is done (written on a hit, merged and filled on a miss)
  val stOff = headStore.addr(2, 0)
  io.dcStore.req.valid     := drainV && !headDev && dcache.B
  io.dcStore.req.bits.addr := headStore.addr
  io.dcStore.req.bits.data := (headStore.data.pad(64) << (stOff << 3))(63, 0)
  io.dcStore.req.bits.mask := (MuxLookup(headStore.size, 1.U(8.W))(Seq(0.U -> 1.U(8.W), 1.U -> 3.U(8.W), 2.U -> 15.U(8.W))) << stOff)(7, 0)
  io.dmemWrite.addr := headStore.addr
  io.dmemWrite.data := headStore.data
  io.dmemWrite.size := headStore.size
  when(doDrain) {
    sq(sqHead).valid := false.B
    sqHead           := sqHead + 1.U
  }

  when(io.flushTag.valid) {
    for (i <- 0 until c.sqEntries) {
      when(sq(i).valid && !sq(i).committed && killedNow(sq(i).robTag)) {
        sq(i).valid := false.B
      }
    }
    val surviving = PopCount(VecInit((0 until c.sqEntries).map { i =>
      sq(i).valid && (sq(i).committed || !killedNow(sq(i).robTag))
    }).asUInt)
    val nextHead = Mux(doDrain, sqHead + 1.U, sqHead)
    val adjSurv  = Mux(doDrain, surviving - 1.U, surviving)
    sqTail := nextHead + adjSurv(sqIdxBits - 1, 0)
  }

  // ---- Load Queue (allocated at dispatch, freed at commit) ----
  val lq = RegInit(VecInit(Seq.fill(c.lqEntries)(0.U.asTypeOf(new LqEntry))))
  val lqCount = PopCount(VecInit(lq.map(_.valid)).asUInt)
  io.lqReady := (lqCount <= (c.lqEntries - c.renameWidth).U) && !io.flushTag.valid

  val waitValid = RegInit(false.B)
  val waitDead  = RegInit(false.B) // in-flight read whose load was flushed: drop its response
  val waitIdx   = RegInit(0.U(lqIdxBits.W))
  val waitDev   = RegInit(false.B) // the read in flight is on the device port
  val devHave   = RegInit(false.B) // its answer, held until the load can return it (respHold)
  val devData   = Reg(UInt(32.W))

  // Not gated by flushTag: the core drops a response whose load is flushed in the same cycle.
  val lqStartVec = VecInit((0 until c.lqEntries).map { li =>
    val le = lq(li)
    val blockedByStore = VecInit((0 until c.sqEntries).map { si =>
      val se      = sq(si)
      val isOlder = se.committed || AgeTag.isOlder(se.robTag, le.robTag, c.robTagBits)
      se.valid && isOlder && !se.addrValid
    }).asUInt.orR
    // A device load starts only when it was renamed serialized (D-092: one that was not is fetched again
    // from the ROB head), as the ROB head, with no older store left, so it is never on a wrong path and
    // sees every older device store done.
    val olderStore = VecInit((0 until c.sqEntries).map { si =>
      val se = sq(si)
      se.valid && (se.committed || AgeTag.isOlder(se.robTag, le.robTag, c.robTagBits))
    }).asUInt.orR
    val devOk = le.robTag === io.robHeadTag && !olderStore
    val mshrWait = if (!dcache) false.B else {
      val d = io.dcLoad
      (le.own && d.mshrValid(le.ownId) && !d.mshrHasLine(le.ownId)) ||
      (le.wConf && d.mshrValid(le.wConfId) && !(le.wConfLine && d.mshrHasLine(le.wConfId))) ||
      (le.wFull && d.mshrValid.asUInt.andR)
    }
    le.valid && le.addrValid && !le.done && !(le.mdpWait && blockedByStore) && !mshrWait &&
      !(DevPort.isDevice(le.addr) && !(le.serial && devOk)) && !(waitValid && waitIdx === li.U)
  })

  val pickIdx  = PriorityEncoder(lqStartVec)
  val canStart = lqStartVec.asUInt.orR && !waitValid && !io.respHold

  val activeIdx  = Mux(waitValid, waitIdx, pickIdx)
  val activeLoad = lq(activeIdx)

  val pickDev  = DevPort.isDevice(lq(pickIdx).addr)
  val devLoadV = canStart && pickDev && !drainDevV
  val devStart = devLoadV && io.dev.req.ready

  io.dmemRead.addr     := activeLoad.addr
  io.dmemRead.reqValid := ((canStart && !pickDev) || (waitValid && !waitDev)) && (!dcache).B
  io.dcLoad.req.valid       := canStart && !pickDev && dcache.B
  io.dcLoad.req.bits.addr   := lq(pickIdx).addr
  io.dcLoad.req.bits.robTag := lq(pickIdx).robTag
  val allFwd   = Wire(Bool()) // every byte of the load comes from the SQ (RSD storeLoadForwarded)
  // the read answered in this cycle (latency 0): the D$ hit, or the SQ has every byte (RSD returns those too)
  val rdNow    = if (dcache) io.dcLoad.hit || allFwd else io.dmemRead.respValid

  io.dev.req.valid      := drainDevV || devLoadV
  io.dev.req.bits.addr  := Mux(drainDevV, headStore.addr, lq(pickIdx).addr)
  io.dev.req.bits.write := drainDevV
  io.dev.req.bits.data  := headStore.data
  io.dev.req.bits.size  := Mux(drainDevV, headStore.size, lq(pickIdx).size)

  // Latency 0: respValid same cycle as canStart. Latency N: after waitValid. A device read always waits.
  val respFire = !io.respHold && Mux(
    waitValid,
    Mux(waitDev, devHave, io.dmemRead.respValid) && !waitDead,
    canStart && !pickDev && rdNow
  )
  val respIdx  = activeIdx
  val respLoad = activeLoad

  when(canStart && !pickDev && !io.dmemRead.respValid && (!dcache).B) {
    waitValid := true.B
    waitDev   := false.B
    waitIdx   := pickIdx
    waitDead  := killedNow(lq(pickIdx).robTag)
  }
  when(devStart) {
    waitValid := true.B
    waitDev   := true.B
    waitIdx   := pickIdx
    waitDead  := killedNow(lq(pickIdx).robTag)
  }
  when(waitValid && waitDev && !devHave && io.dev.resp.valid) {
    devHave := true.B
    devData := io.dev.resp.bits
  }
  when(waitValid) {
    when(waitDev) {
      when(devHave && (respFire || waitDead)) {
        waitValid := false.B
        devHave   := false.B
      }.elsewhen(killedNow(lq(waitIdx).robTag)) {
        waitDead := true.B
      }
    }.otherwise {
      when(io.dmemRead.respValid) {
        waitValid := false.B
      }.elsewhen(killedNow(lq(waitIdx).robTag)) {
        waitDead := true.B
      }
    }
  }

  val fwdBytes = Wire(Vec(4, UInt(8.W)))
  val fwdHits  = Wire(Vec(4, Bool()))
  val fwdAll   = Wire(Vec(4, Bool()))
  for (b <- 0 until 4) {
    val byteAddr = respLoad.addr + b.U
    var curByte  = 0.U(8.W)
    var fwdHit   = false.B
    for (step <- 0 until c.sqEntries) {
      val si      = (sqHead + step.U)(sqIdxBits - 1, 0)
      val se      = sq(si)
      val isOlder = se.committed || AgeTag.isOlder(se.robTag, respLoad.robTag, c.robTagBits)
      val diff    = byteAddr - se.addr
      val hit     = se.valid && se.addrValid && isOlder && (diff < nBytes(se.size))
      val stByte  = MuxLookup(diff(1, 0), se.data(7, 0))(
        Seq(
          0.U -> se.data(7, 0),
          1.U -> se.data(15, 8),
          2.U -> se.data(23, 16),
          3.U -> se.data(31, 24)
        )
      )
      curByte = Mux(hit, stByte, curByte)
      fwdHit = fwdHit || hit
    }
    fwdBytes(b) := curByte
    fwdHits(b)  := fwdHit
    fwdAll(b)   := fwdHit || b.U >= nBytes(respLoad.size)
  }
  allFwd := fwdAll.asUInt.andR

  // ---- the next cycle (MA): the line comes out of the D$'s block RAM, and the bytes from the SQ are put over it ----
  val maUnsigned = RegNext(respLoad.unsigned)
  val maOther    = RegNext(Mux(waitValid && waitDev, devData, io.dmemRead.data))
  val maFromDc   = RegNext(!(waitValid && waitDev)) && dcache.B
  val maWord     = Mux(maFromDc, (io.dcLoad.data >> (RegNext(respLoad.addr(2, 0)) << 3))(31, 0), maOther)
  val maFwdHits  = RegNext(fwdHits)
  val maFwdBytes = RegNext(fwdBytes)
  val rawWord    = VecInit((0 until 4).map(b => Mux(maFwdHits(b), maFwdBytes(b), maWord(8 * b + 7, 8 * b)))).asUInt
  val extData = MuxLookup(RegNext(respLoad.size), rawWord)(
    Seq(
      0.U -> Mux(maUnsigned, Cat(0.U(24.W), rawWord(7, 0)), Cat(Fill(24, rawWord(7)), rawWord(7, 0))),
      1.U -> Mux(maUnsigned, Cat(0.U(16.W), rawWord(15, 0)), Cat(Fill(16, rawWord(15)), rawWord(15, 0))),
      2.U -> rawWord
    )
  )

  // the load that got an MSHR got its data: the MSHR may be freed (two cycles later, RSD RW stage)
  // (also one it got in this very lookup, when the SQ had every byte: RSD frees it the same way)
  val allocNow = canStart && !pickDev && io.dcLoad.alloc
  io.dcLoad.release.valid := respFire && (respLoad.own || allocNow) && dcache.B
  io.dcLoad.release.bits  := Mux(respLoad.own, respLoad.ownId, io.dcLoad.allocId)
  io.loadResp.valid       := respFire
  io.loadResp.bits.robTag := respLoad.robTag
  io.loadResp.bits.prd    := respLoad.prd
  io.loadResp.bits.hasRd  := respLoad.hasRd
  io.loadData             := extData

  val headOh = VecInit(lq.map(e => e.valid && e.robTag === io.robHeadTag))
  io.headGh  := Mux1H(headOh, lq.map(_.ghSnap))
  io.headRas := Mux1H(headOh, lq.map(_.rasSnap))
  private def headLoad(p: LqEntry => Bool): Bool =
    VecInit(lq.zip(headOh).map { case (e, h) => h && e.addrValid && !e.done && p(e) }).asUInt.orR
  io.forwarded := respFire && allFwd
  io.askMissed := VecInit(lq.map(e => e.valid && e.robTag === io.askTag && (e.own || e.wConf || e.wFull))).asUInt.orR
  io.headMiss := headLoad(e => !DevPort.isDevice(e.addr) && (e.own || e.wConf || e.wFull))
  io.headDev  := headLoad(e => DevPort.isDevice(e.addr))
  io.lqFull   := lqCount > (c.lqEntries - c.renameWidth).U
  io.sqFull   := sqCount > (c.sqEntries - c.renameWidth).U

  // ---- Ordering violation: an applied store vs younger loads that already have data ----
  val violVec = VecInit((0 until c.lqEntries).map { li =>
    val le      = lq(li)
    val hasData = le.done || (respFire && respIdx === li.U)
    val hitAny = VecInit((0 until c.storeIssueWidth).map { p =>
      val st      = stg(p)
      val sEnd    = st.addr +& nBytes(st.size)
      val lEnd    = le.addr +& nBytes(le.size)
      val overlap = (st.addr < lEnd) && (le.addr < sEnd)
      applyV(p) && AgeTag.isOlder(st.robTag, le.robTag, c.robTagBits) && overlap
    }).asUInt.orR
    le.valid && hasData && hitAny
  })
  val violOldest = (0 until c.lqEntries).map(i => (violVec(i), i.U(lqIdxBits.W))).reduce { (a, b) =>
    val takeB = b._1 && (!a._1 || AgeTag.isOlder(lq(b._2).robTag, lq(a._2).robTag, c.robTagBits))
    (a._1 || b._1, Mux(takeB, b._2, a._2))
  }
  val violLoad = lq(violOldest._2)
  io.violation.valid        := violOldest._1
  io.violation.bits.robTag  := violLoad.robTag
  io.violation.bits.pc      := violLoad.pc
  io.violation.bits.ghSnap  := violLoad.ghSnap
  io.violation.bits.rasSnap := violLoad.rasSnap

  // ---- LQ entry updates (later `when`s win) ----
  val allocMask = Wire(Vec(c.renameWidth, UInt(c.lqEntries.W)))
  var lqFree    = ~VecInit(lq.map(_.valid)).asUInt
  for (k <- 0 until c.renameWidth) {
    val doEnq = io.loadEnq(k).valid && io.lqReady
    val oh    = UIntToOH(PriorityEncoder(lqFree), c.lqEntries)
    allocMask(k) := Mux(doEnq, oh, 0.U(c.lqEntries.W))
    lqFree        = lqFree & ~allocMask(k)
  }

  for (i <- 0 until c.lqEntries) {
    val allocHits = VecInit((0 until c.renameWidth).map(k => allocMask(k)(i)))
    when(allocHits.asUInt.orR) {
      val e = Wire(new LqEntry)
      e := 0.U.asTypeOf(new LqEntry)
      e.valid  := true.B
      e.robTag := io.loadEnq(PriorityEncoder(allocHits)).bits
      lq(i) := e
    }
    for (p <- 0 until c.loadIssueWidth) {
      val le = io.loadExec(p)
      when(le.valid && !killedNow(le.bits.robTag) && lq(i).valid && lq(i).robTag === le.bits.robTag) {
        lq(i).addrValid := true.B
        lq(i).done      := false.B
        lq(i).mdpWait   := le.bits.mdpWait
        lq(i).prd       := le.bits.prd
        lq(i).hasRd     := le.bits.hasRd
        lq(i).addr      := le.bits.addr
        lq(i).size      := le.bits.size
        lq(i).unsigned  := le.bits.unsigned
        lq(i).pc        := le.bits.pc
        lq(i).ghSnap    := le.bits.ghSnap
        lq(i).rasSnap   := le.bits.rasSnap
        lq(i).serial    := le.bits.serial
      }
    }
    when(respFire && respIdx === i.U) {
      lq(i).done := true.B
      lq(i).own  := false.B
    }
    // D$ lookup of this entry without data: what to wait for
    if (dcache) when(canStart && !pickDev && pickIdx === i.U && !respFire) {
      val d = io.dcLoad
      lq(i).wConf     := d.conflict
      lq(i).wConfId   := d.conflictId
      lq(i).wConfLine := d.conflictSameLine
      lq(i).wFull     := d.full
      when(d.alloc) {
        lq(i).own   := true.B
        lq(i).ownId := d.allocId
      }
    }
    for (s <- 0 until c.commitWidth) {
      when(io.commit(s).valid && lq(i).valid && lq(i).robTag === io.commit(s).bits.robTag) {
        lq(i).valid := false.B
      }
    }
    when(lq(i).valid && killedNow(lq(i).robTag)) {
      lq(i).valid := false.B
    }
  }
}
