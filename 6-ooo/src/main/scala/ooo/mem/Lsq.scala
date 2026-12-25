// SPDX-License-Identifier: MIT
package ooo.mem

import chisel3._
import chisel3.util._
import ooo.common.{AgeTag, CommitRecord, LutRam, LutRamWrite}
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
  val dev       = Bool() // DevPort.isDevice(addr), found when the address is written
  val size      = UInt(2.W)
  val unsigned  = Bool()
  val serial    = Bool() // renamed serialized after a refetch: may access a device (D-092)
  // D$ (M5): MSHR this load got on a miss (freed when it gets data), and what it waits for
  val own       = Bool()
  val ownId     = UInt(log2Ceil(c.dcacheMshrs max 2).W)
  val wConf     = Bool() // its set has an MSHR: wait for MSHR wConfId (to have the line, if wConfLine; else to be freed)
  val wConfId   = UInt(log2Ceil(c.dcacheMshrs max 2).W)
  val wConfLine = Bool()
  val wFull     = Bool() // missed with every MSHR taken: wait until one is free
}

/** What a load carries only to be fetched again, kept beside the LQ entries ([[Lsq.restart]]). */
class LoadRestart(implicit c: CoreConfig) extends Bundle {
  val pc      = UInt(32.W)
  val ghSnap  = UInt(c.historyBits.W)
}

class StoreExecReq(implicit c: CoreConfig) extends Bundle {
  val robTag = UInt(c.robTagBits.W)
  val idx    = UInt(c.lsqIdxBits.W) // its SQ entry (D-135)
  val addr   = UInt(32.W)
  val data   = UInt(32.W)
  val size   = UInt(2.W)
}

class LoadExecReq(implicit c: CoreConfig) extends Bundle {
  val robTag   = UInt(c.robTagBits.W)
  val idx      = UInt(c.lsqIdxBits.W) // its LQ entry (D-135)
  val prd      = UInt(c.prfIdxBits.W)
  val hasRd    = Bool()
  val addr     = UInt(32.W)
  val size     = UInt(2.W)
  val unsigned = Bool()
  val mdpWait  = Bool()
  val pc       = UInt(32.W)
  val ghSnap   = UInt(c.historyBits.W)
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
}

/** What a load needs to be fetched again: its pc and history. */
class LsqViolationInfo(implicit c: CoreConfig) extends Bundle {
  val pc     = UInt(32.W)
  val ghSnap = UInt(c.historyBits.W)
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
    d.mshrHasLineNext.foreach(_ := false.B)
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
    /** The rename group of `storeEnq` and `loadEnq` is dispatched in this cycle. */
    val enqGo       = Input(Bool())
    val sqReady     = Output(Bool())
    val sqEmpty     = Output(Bool()) // no store, committed or not (D-090)
    val loadEnq     = Input(Vec(c.renameWidth, Valid(UInt(c.robTagBits.W))))
    /** The SQ / LQ entry that each slot of `storeEnq` / `loadEnq` gets: the op carries it to EX and the ROB (D-135). */
    val storeEnqIdx = Output(Vec(c.renameWidth, UInt(c.lsqIdxBits.W)))
    val loadEnqIdx  = Output(Vec(c.renameWidth, UInt(c.lsqIdxBits.W)))
    val lqReady     = Output(Bool())
    val storeExec   = Input(Vec(c.storeIssueWidth, Valid(new StoreExecReq)))
    val storeDone   = Output(Vec(c.storeIssueWidth, Valid(UInt(c.robTagBits.W))))
    val loadExec    = Input(Vec(c.loadIssueWidth, Valid(new LoadExecReq)))
    /** A CSR op is in MT on the load pipe: return no load this cycle (register-driven). A read that
      * ends in this cycle is not taken, and its load reads again. */
    val respHold    = Input(Bool())
    /** With `deepLoad`: `respHold` of the next cycle, so that no load starts that would answer then. */
    val respHoldNext = Input(Bool())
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
    val robHeadIdx  = Input(UInt(c.lsqIdxBits.W)) // `lsqIdx` of the ROB head
    /** History and RAS snapshot of the load at the ROB head, for a device-load refetch (D-092). */
    /** pc and history of the violating load: with `violLate` in the same WB cycle as `violation` (D-150), otherwise a
      * cycle after `violation` (D-120). */
    val violationInfo = Output(new LsqViolationInfo)
    val headGh      = Output(UInt(c.historyBits.W))
    /** For the cycle accounting: the load at the ROB head missed the D$ / is a device load, and has no data yet. */
    val headMiss    = Output(Bool())
    val headDev     = Output(Bool())
    val lqFull      = Output(Bool())
    /** A load got all its bytes from the SQ. */
    val forwarded   = Output(Bool())
    /** The load with tag `askTag` has no data yet because of a D$ miss (its own, or it waits for an MSHR). */
    val askTag      = Input(UInt(c.robTagBits.W))
    val askIdx      = Input(UInt(c.lsqIdxBits.W))
    val askMissed   = Output(Bool())
    val sqFull      = Output(Bool())
  })

  def killedNow(tag: UInt): Bool =
    io.flushTag.valid && AgeTag.isOlder(io.flushTag.bits, tag, c.robTagBits)

  def nBytes(size: UInt): UInt = MuxLookup(size, 1.U(3.W))(Seq(0.U -> 1.U, 1.U -> 2.U, 2.U -> 4.U))

  // Accesses are aligned (a misaligned one faults in EX), so each is inside one word: two overlap if the word is the same
  // and the byte lanes meet.
  def lanes(addr: UInt, size: UInt): UInt =
    (MuxLookup(size, 1.U(4.W))(Seq(0.U -> 1.U(4.W), 1.U -> 3.U(4.W), 2.U -> 15.U(4.W))) << addr(1, 0))(3, 0)
  def wordOf(addr: UInt): UInt = addr(31, 2)
  for (p <- 0 until c.loadIssueWidth) {
    val b = io.loadExec(p).bits
    assert(!io.loadExec(p).valid || lanes(b.addr, 2.U) === 15.U || b.size === 0.U || (b.size === 1.U && !b.addr(0)), "misaligned load in the LSQ")
  }
  for (p <- 0 until c.storeIssueWidth) {
    val b = io.storeExec(p).bits
    assert(!io.storeExec(p).valid || lanes(b.addr, 2.U) === 15.U || b.size === 0.U || (b.size === 1.U && !b.addr(0)), "misaligned store in the LSQ")
  }
  /** The first set bit of `v` from `head` upwards, around the queue, one-hot. */
  def firstFrom(v: UInt, head: UInt): UInt = {
    val n  = v.getWidth
    val up = v & (Fill(n, 1.U(1.W)) << head)(n - 1, 0)
    Mux(up.orR, PriorityEncoderOH(up), PriorityEncoderOH(v))
  }
  /** The last one, i.e. the youngest entry of the SQ. */
  def lastFrom(v: UInt, head: UInt): UInt = {
    val n   = v.getWidth
    val low = v & ~(Fill(n, 1.U(1.W)) << head)(n - 1, 0)
    def top(x: UInt) = Reverse(PriorityEncoderOH(Reverse(x)))
    Mux(low.orR, top(low), top(v))
  }

  // ---- Store Queue (circular FIFO) ----
  val sq     = RegInit(VecInit(Seq.fill(c.sqEntries)(0.U.asTypeOf(new SqEntry))))
  val sqHead = RegInit(0.U(sqIdxBits.W))
  val sqTail = RegInit(0.U(sqIdxBits.W))

  val sqCount = PopCount(VecInit(sq.map(_.valid)).asUInt)
  // Room for a whole rename group. The core dispatches only with room and without a flush (`enqGo`).
  io.sqReady := sqCount <= (c.sqEntries - c.renameWidth).U
  io.sqEmpty := sqCount === 0.U
  // The places of the group's entries do not depend on whether it is dispatched in this cycle; only the writes do
  // (D-120: the dispatch decision waits on the recovery signals, which were before the allocation on a slowest path).
  val enqGo = io.enqGo && !io.flushTag.valid

  var sTail = sqTail
  for (i <- 0 until c.renameWidth) {
    val want  = io.storeEnq(i).valid
    val doEnq = want && enqGo
    io.storeEnqIdx(i) := sTail
    when(doEnq) {
      val e = Wire(new SqEntry)
      e := 0.U.asTypeOf(new SqEntry)
      e.valid  := true.B
      e.robTag := io.storeEnq(i).bits
      sq(sTail) := e
    }
    sTail = Mux(want, sTail + 1.U, sTail)
  }
  when(enqGo)(sqTail := sTail)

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
    // the store's own entry, carried with it (D-135: was a search by ROB tag)
    val si = stg(p).idx(sqIdxBits - 1, 0)
    assert(!applyV(p) || isStoreOf(sq(si), stg(p).robTag), "a store applied to an SQ entry that is not its own")
    when(applyV(p)) {
      sq(si).addrValid := true.B
      sq(si).addr      := stg(p).addr
      sq(si).data      := stg(p).data
      sq(si).size      := stg(p).size
    }
  }

  // With one store port the store data is kept in LUT RAM, not in the entries' flip-flops: once as written, read for the
  // head and at commit, and once for each byte lane of the word, as that lane is written (the byte of a byte store, the
  // half of a half store), read for forwarding at the store each lane chose. The data of an entry is read only once its
  // address is valid, which comes with the data.
  private val lutData = c.storeIssueWidth == 1
  def laneByte(d: UInt, size: UInt, l: Int): UInt = {
    val b = (0 until 4).map(i => d(8 * i + 7, 8 * i))
    MuxLookup(size, b(0))(Seq(1.U -> b(l % 2), 2.U -> b(l)))
  }
  val fwdIdx = Wire(Vec(4, UInt(sqIdxBits.W)))
  val (rawRd, laneRd) = if (!lutData) (Seq.empty[UInt], Seq.empty[UInt]) else {
    val si  = stg(0).idx(sqIdxBits - 1, 0)
    val raw = Wire(Valid(new LutRamWrite(c.sqEntries, 32)))
    raw.valid     := applyV(0)
    raw.bits.addr := si
    raw.bits.data := stg(0).data
    val rr = LutRam(c.sqEntries, 32, sqHead +: (0 until c.commitWidth).map(s => io.commit(s).bits.lsqIdx(sqIdxBits - 1, 0)), raw, clock)
    val lr = (0 until 4).map { l =>
      val w = Wire(Valid(new LutRamWrite(c.sqEntries, 8)))
      w.valid     := applyV(0)
      w.bits.addr := si
      w.bits.data := laneByte(stg(0).data, stg(0).size, l)
      LutRam(c.sqEntries, 8, Seq(fwdIdx(l)), w, clock).head
    }
    (rr, lr)
  }

  for (s <- 0 until c.commitWidth) {
    val cm = io.commit(s)
    // the store's own entry, from the ROB (D-135: was a search by ROB tag)
    val isSt = cm.valid && cm.bits.inst(6, 0) === "b0100011".U
    val ce   = sq(cm.bits.lsqIdx(sqIdxBits - 1, 0))
    assert(!isSt || isStoreOf(ce, cm.bits.robTag), "a committed store whose SQ entry is not its own")
    io.commitStore(s).valid      := isSt && ce.addrValid
    io.commitStore(s).bits.addr  := ce.addr
    io.commitStore(s).bits.data  := (if (lutData) rawRd(1 + s) else ce.data)
    io.commitStore(s).bits.bytes := nBytes(ce.size)
    when(isSt) {
      sq(cm.bits.lsqIdx(sqIdxBits - 1, 0)).committed := true.B
    }
  }

  val headStore = sq(sqHead)
  val headData  = if (lutData) rawRd.head else headStore.data
  if (lutData) assert(!(headStore.valid && headStore.addrValid) || headData === headStore.data, "SQ data RAM")
  // The address of the head store is kept in a register, written with the next value of the entry that is the head in
  // the next cycle, so the D$ tag read of the drain starts from a register and not from a choice among the entries.
  val headAddr = RegInit(0.U(32.W))
  def addrNext(j: UInt): UInt = (0 until c.storeIssueWidth).foldLeft(sq(j).addr) { (a, p) =>
    Mux(applyV(p) && stg(p).idx(sqIdxBits - 1, 0) === j, stg(p).addr, a)
  }
  val headDev   = DevPort.isDevice(headAddr)
  // A committed store to a device goes out on the device port, and waits there until it is taken.
  val drainV    = headStore.valid && headStore.committed && headStore.addrValid
  val drainDevV = drainV && headDev
  val doDrain   = drainV && Mux(headDev, io.dev.req.ready, if (dcache) io.dcStore.done else true.B)
  io.dmemWrite.en   := doDrain && !headDev && (!dcache).B
  // D$: the store at the head asks until it is done (written on a hit, merged and filled on a miss)
  val stOff = headAddr(2, 0)
  io.dcStore.req.valid     := drainV && !headDev && dcache.B
  io.dcStore.req.bits.addr := headAddr
  io.dcStore.req.bits.data := (headData.pad(64) << (stOff << 3))(63, 0)
  io.dcStore.req.bits.mask := (MuxLookup(headStore.size, 1.U(8.W))(Seq(0.U -> 1.U(8.W), 1.U -> 3.U(8.W), 2.U -> 15.U(8.W))) << stOff)(7, 0)
  io.dmemWrite.addr := headAddr
  io.dmemWrite.data := headData
  io.dmemWrite.size := headStore.size
  when(doDrain) {
    sq(sqHead).valid := false.B
    sqHead           := sqHead + 1.U
  }
  headAddr := Mux(doDrain, addrNext(sqHead + 1.U), addrNext(sqHead))
  io.dcStore.early.next(0) := addrNext(sqHead + 1.U)
  io.dcStore.early.next(1) := addrNext(sqHead)
  io.dcStore.early.pick0   := RegNext(doDrain, false.B)
  assert(!headStore.addrValid || headAddr === headStore.addr, "SQ head address register")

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
  io.lqReady := lqCount <= (c.lqEntries - c.renameWidth).U

  val waitValid = RegInit(false.B)
  val waitDead  = RegInit(false.B) // in-flight read whose load was flushed: drop its response
  val waitIdx   = RegInit(0.U(lqIdxBits.W))
  val waitDev   = RegInit(false.B) // the read in flight is on the device port
  val devHave   = RegInit(false.B) // its answer, held until the load can return it (respHold)
  val devData   = Reg(UInt(32.W))

  // deepLoad (D-124): a load starts in MT1 (pick, D$ lookup, SQ forwarding check) and answers in MT2 from registers.
  val deep = c.deepLoad
  require(!deep || dcache, "deepLoad needs the D$")
  val mt1V   = RegInit(false.B) // a load started on the D$ in the last cycle
  val mt1Idx = RegInit(0.U(lqIdxBits.W))
  val mt1Rd  = RegInit(false.B) // it had its data: the D$ hit, or the SQ had every byte
  val mt1Fwd = RegInit(false.B) // the SQ had every byte
  val mt1Ord = RegInit(false.B) // a store that it did not see was applied in that cycle

  // fwdOnHit (D-125): the load that missed the D$ in the last cycle but had every byte in the SQ answers now (`late`).
  val fh = c.fwdOnHit
  require(!fh || (dcache && !deep), "fwdOnHit needs the D$ and not deepLoad")
  val lateV   = RegInit(false.B)
  val lateIdx = RegInit(0.U(lqIdxBits.W))
  val lateOrd = RegInit(false.B) // a store that it did not see was applied in that cycle

  // The oldest store without an address: a load waits for one of those exactly if it is younger than this one.
  val unknownV   = VecInit(sq.map(e => e.valid && !e.addrValid)).asUInt
  val anyUnknown = unknownV.orR
  val unknownTag = Mux1H(firstFrom(unknownV, sqHead), sq.map(_.robTag))

  // A load predicted to depend on a store waits while a store older than it has no address. Worked out from the state
  // of the last cycle (D-120: the search from the SQ head was on the slowest path). A load has its address a few cycles
  // after its entry is allocated, so the bit is current by then; when a store gets its address, a waiting load can
  // start a cycle later than before.
  val blockedNow      = VecInit(lq.map(le => anyUnknown && AgeTag.isOlder(unknownTag, le.robTag, c.robTagBits)))
  val blockedByStoreR = RegNext(blockedNow)

  // Not gated by flushTag: the core drops a response whose load is flushed in the same cycle.
  // With loadFromReg the choice for the next cycle is made from this cycle's state, so a load starts in the same cycle as
  // without it (it ends in a register, not at the D$).
  val lfrEarly = c.loadFromReg && dcache && !deep && !c.fwdOnHit && c.loadIssueWidth == 1
  // The same as `blockedNow`, kept as a matrix instead of searched from the SQ head: bit (l, s) says that store s is older
  // than load l and has no address. A load's row is written when it is allocated (the stores without an address then,
  // and those of its own group before it); a store's column is cleared when it is allocated (it is younger than every
  // load there) and when it gets its address. A flushed store is younger than every load that survives the flush.
  val olderUnknown = RegInit(VecInit(Seq.fill(c.lqEntries)(0.U(c.sqEntries.W))))
  val storeApplied = (0 until c.sqEntries).map(si => (0 until c.storeIssueWidth).map(p =>
    applyV(p) && stg(p).idx(sqIdxBits - 1, 0) === si.U).foldLeft(false.B)(_ || _))
  val appliedMask  = VecInit(storeApplied).asUInt
  val storeEnqMask = (0 until c.renameWidth).map(k => Mux(io.storeEnq(k).valid && enqGo, UIntToOH(io.storeEnqIdx(k), c.sqEntries), 0.U))
  val blockedM     = VecInit(olderUnknown.map(_.orR))
  val lqStartVec = VecInit((0 until c.lqEntries).map { li =>
    val le = lq(li)
    val blockedByStore = if (lfrEarly) blockedM(li) else blockedByStoreR(li)
    if (lfrEarly) assert(!(le.valid && le.addrValid && !le.done) || blockedM(li) === blockedNow(li), "the store matrix differs from the search")
    // A device load starts only when it was renamed serialized (D-092: one that was not is fetched again
    // from the ROB head), as the ROB head, with no older store left, so it is never on a wrong path and
    // sees every older device store done. The stores older than the ROB head are the committed ones, at the SQ's head.
    val olderStore = headStore.valid && headStore.committed
    val devOk = le.robTag === io.robHeadTag && !olderStore
    val mshrWait = if (!dcache) false.B else {
      val d = io.dcLoad
      val has = if (lfrEarly) d.mshrHasLineNext else d.mshrHasLine // with loadFromReg it starts in the next cycle
      (le.own && d.mshrValid(le.ownId) && !has(le.ownId)) ||
      (le.wConf && d.mshrValid(le.wConfId) && !(le.wConfLine && has(le.wConfId))) ||
      (le.wFull && d.mshrValid.asUInt.andR)
    }
    le.valid && le.addrValid && !le.done && !(le.mdpWait && blockedByStore) && !mshrWait &&
      !(le.dev && !(le.serial && devOk)) && !(waitValid && waitIdx === li.U) &&
      !(if (deep) mt1V && mt1Idx === li.U else false.B)
  })

  // pickAhead (D-125): which load asks, and its address, tag and size, from registers.
  // loadFromReg (D-138): the same, and whether each of them may start is decided when it is chosen, not in the cycle it
  // reads the D$.
  val lfr = c.loadFromReg && dcache && !deep && !fh && c.loadIssueWidth == 1
  val pa  = c.pickAhead || lfr
  require(!pa || (dcache && !deep && c.loadIssueWidth == 1), "pickAhead needs the D$, one load lane and not deepLoad")
  class Pick extends Bundle {
    val idx      = UInt(lqIdxBits.W)
    val addr     = UInt(32.W)
    val tag      = UInt(c.robTagBits.W)
    val size     = UInt(2.W)
    val dev      = Bool()
    val prd      = UInt(c.prfIdxBits.W)
    val hasRd    = Bool()
    val unsigned = Bool()
  }
  val freshV = RegInit(false.B) // the load whose address came in the last cycle
  val fresh  = Reg(new Pick)
  val retryV = RegInit(false.B) // picked in the last cycle from the others that could start
  val retry  = Reg(new Pick)
  // (with loadFromReg both were checked when chosen; what can change in between makes it miss again at worst)
  val freshOk  = if (lfr) freshV else freshV && lqStartVec(fresh.idx)
  val retryOk  = if (lfr) retryV else retryV && lqStartVec(retry.idx)
  // with loadFromReg the older of the two starts (decided when they were chosen); the other starts later from the LQ
  val retryFirst = RegInit(false.B)
  // with loadFromReg: which stores are older than each of the two, found when they were chosen. A store allocated since
  // then is younger; its bit is cleared.
  val olderRowF = Reg(UInt(c.sqEntries.W))
  val olderRowR = Reg(UInt(c.sqEntries.W))
  // with loadFromReg: which SQ entries hold the word of each of the two, found when they were chosen (with the store
  // addresses written in that cycle), so no address compare is left between the choice and the answer
  val wordRowF = Reg(UInt(c.sqEntries.W))
  val wordRowR = Reg(UInt(c.sqEntries.W))
  val wordAhead = lfr && !deep && !fh
  val useFresh   = if (lfr) freshOk && !(retryOk && retryFirst) else freshOk
  val pickE    = WireInit(lq(PriorityEncoder(lqStartVec)))
  val pickIdx  = if (pa) Mux(useFresh, fresh.idx, retry.idx) else PriorityEncoder(lqStartVec)
  if (pa) {
    val p = Mux(useFresh, fresh, retry)
    pickE.addr   := p.addr
    pickE.robTag := p.tag
    pickE.size   := p.size
    if (lfr) {
      pickE.prd      := p.prd
      pickE.hasRd    := p.hasRd
      pickE.unsigned := p.unsigned
    }
  }
  val pickDevR = Mux(useFresh, fresh.dev, retry.dev)
  val canStart = (if (pa) freshOk || retryOk else lqStartVec.asUInt.orR) && !waitValid && !(if (deep) io.respHoldNext else io.respHold) &&
    !(if (fh) lateV else false.B) // the answer of this cycle is the late load's

  val activeIdx  = Mux(waitValid, waitIdx, pickIdx)
  val activeLoad = lq(activeIdx)

  val pickDev  = if (pa) pickDevR else DevPort.isDevice(pickE.addr)
  val devLoadV = canStart && pickDev && !drainDevV
  val devStart = devLoadV && io.dev.req.ready

  io.dmemRead.addr     := activeLoad.addr
  io.dmemRead.reqValid := ((canStart && !pickDev) || (waitValid && !waitDev)) && (!dcache).B
  io.dcLoad.req.valid       := canStart && !pickDev && dcache.B
  io.dcLoad.req.bits.addr   := pickE.addr
  io.dcLoad.early := DontCare // set below with pickAhead
  io.dcLoad.req.bits.robTag := pickE.robTag
  val allFwd   = Wire(Bool()) // every byte of the load comes from the SQ (RSD storeLoadForwarded)
  // the read answered in this cycle (latency 0): the D$ hit, or the SQ has every byte (RSD returns those too)
  val rdNow    = if (fh) io.dcLoad.hit else if (dcache) io.dcLoad.hit || allFwd else io.dmemRead.respValid

  io.dev.req.valid      := drainDevV || devLoadV
  io.dev.req.bits.addr  := Mux(drainDevV, headAddr, pickE.addr)
  io.dev.req.bits.write := drainDevV
  io.dev.req.bits.data  := headData
  io.dev.req.bits.size  := Mux(drainDevV, headStore.size, pickE.size)

  // Latency 0: respValid same cycle as canStart. Latency N: after waitValid. A device read always waits.
  val respFire = !io.respHold && Mux(
    waitValid,
    Mux(waitDev, devHave, io.dmemRead.respValid) && !waitDead,
    if (deep) mt1V && lq(mt1Idx).valid && mt1Rd
    else if (fh) Mux(lateV, lq(lateIdx).valid, canStart && !pickDev && rdNow)
    else canStart && !pickDev && rdNow
  )
  val respIdx  = if (deep) Mux(waitValid, waitIdx, mt1Idx) else if (fh) Mux(waitValid, waitIdx, Mux(lateV, lateIdx, pickIdx)) else activeIdx
  val respLoad = WireInit(lq(respIdx))
  val waitAddr = WireDefault(respLoad.addr) // the address of the device read in flight (from a register with loadFromReg)
  if (lfr) { // the load that starts and answers now: from the registers. The waiting one (a device read) is kept in
    // registers too when it starts, so no LQ entry is chosen on the way to the SQ compares.
    val w = RegEnable(pickE, devStart)
    assert(!(waitValid && waitDev && !waitDead) || (w.robTag === lq(waitIdx).robTag && w.addr === lq(waitIdx).addr &&
      w.prd === lq(waitIdx).prd && w.hasRd === lq(waitIdx).hasRd && w.size === lq(waitIdx).size &&
      w.unsigned === lq(waitIdx).unsigned), "LSQ wait copy")
    respLoad.robTag   := Mux(waitValid, w.robTag, pickE.robTag)
    respLoad.prd      := Mux(waitValid, w.prd, pickE.prd)
    respLoad.hasRd    := Mux(waitValid, w.hasRd, pickE.hasRd)
    respLoad.addr     := Mux(waitValid, w.addr, pickE.addr)
    waitAddr          := w.addr
    respLoad.size     := Mux(waitValid, w.size, pickE.size)
    respLoad.unsigned := Mux(waitValid, w.unsigned, pickE.unsigned)
  }
  // the load whose bytes are looked for in the SQ: the one that answers, or with deepLoad or fwdOnHit the one that starts
  val cmpLoad  = if (deep || fh) pickE else respLoad

  when(canStart && !pickDev && !io.dmemRead.respValid && (!dcache).B) {
    waitValid := true.B
    waitDev   := false.B
    waitIdx   := pickIdx
    waitDead  := killedNow(pickE.robTag)
  }
  when(devStart) {
    waitValid := true.B
    waitDev   := true.B
    waitIdx   := pickIdx
    waitDead  := killedNow(pickE.robTag)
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

  // Per byte lane of the word, the youngest older store that writes it
  val ageNow   = VecInit(sq.map(e => AgeTag.isOlder(e.robTag, cmpLoad.robTag, c.robTagBits))).asUInt
  val cmpOlder = if (!lfr) ageNow else {
    val enqM      = storeEnqMask.reduce(_ | _)
    val pickOlder = Mux(useFresh, olderRowF, olderRowR)
    val waitOlder = Reg(UInt(c.sqEntries.W)) // the device read in flight, kept as `w` is
    waitOlder := Mux(devStart, pickOlder, waitOlder) & ~enqM
    val r     = Mux(waitValid, waitOlder, pickOlder)
    val check = VecInit(sq.map(e => e.valid && e.addrValid && !e.committed)).asUInt
    assert(!(canStart || waitValid && !waitDead) || ((r ^ ageNow) & check) === 0.U, "LSQ older store row")
    r
  }
  val wordEq: UInt = if (!wordAhead) VecInit(sq.map(e => wordOf(e.addr) === wordOf(cmpLoad.addr))).asUInt else {
    val live = VecInit(sq.map(e => wordOf(e.addr) === wordOf(waitAddr))).asUInt
    val row  = Mux(useFresh, wordRowF, wordRowR)
    val now  = VecInit(sq.map(e => wordOf(e.addr) === wordOf(pickE.addr))).asUInt
    val chk  = VecInit(sq.map(e => e.valid && e.addrValid)).asUInt
    assert(!(canStart && !waitValid) || ((row ^ now) & chk) === 0.U, "LSQ word row")
    // the device read in flight keeps its row too: taken from the pick when it starts, and each store written while it
    // waits is compared once with its address
    val rowW    = Reg(UInt(c.sqEntries.W))
    val baseW   = Mux(devStart, row, rowW)
    val addrW   = Mux(devStart, pickE.addr, waitAddr)
    val eqStgW  = (0 until c.storeIssueWidth).map(p => wordOf(stg(p).addr) === wordOf(addrW))
    rowW := VecInit((0 until c.sqEntries).map { i =>
      (0 until c.storeIssueWidth).foldLeft(baseW(i)) { (e, p) => Mux(applyV(p) && stg(p).idx(sqIdxBits - 1, 0) === i.U, eqStgW(p), e) }
    }).asUInt
    assert(!(waitValid && !waitDead) || ((rowW ^ live) & chk) === 0.U, "LSQ word row of the wait")
    Mux(waitValid, rowW, row)
  }
  val sqOlder = VecInit(sq.zipWithIndex.map { case (e, i) =>
    e.valid && e.addrValid && wordEq(i) && (e.committed || cmpOlder(i))
  }).asUInt
  val sqLanes  = sq.map(e => lanes(e.addr, e.size))
  val laneHits = VecInit((0 until 4).map(l => sqOlder & VecInit(sqLanes.map(_(l))).asUInt))
  val fwdHits  = VecInit(laneHits.map(_.orR))
  val fwdOh    = (0 until 4).map(l => lastFrom(laneHits(l), sqHead))
  val fwdFF    = VecInit((0 until 4).map(l => Mux1H(fwdOh(l), sq.map(e => laneByte(e.data, e.size, l)))))
  for (l <- 0 until 4) fwdIdx(l) := OHToUInt(fwdOh(l))
  val fwdBytes = if (!lutData) fwdFF else {
    for (l <- 0 until 4) assert(!fwdHits(l) || laneRd(l) === fwdFF(l), "SQ lane RAM")
    VecInit(laneRd)
  }
  allFwd := (lanes(cmpLoad.addr, cmpLoad.size) & ~fwdHits.asUInt) === 0.U
  if (deep) {
    mt1V   := canStart && !pickDev
    mt1Idx := pickIdx
    mt1Rd  := io.dcLoad.hit || allFwd
    mt1Fwd := allFwd
  }
  if (fh) {
    lateV   := canStart && !pickDev && !io.dcLoad.hit && allFwd
    lateIdx := pickIdx
  }

  // ---- the next cycle (MA): the line comes out of the D$'s block RAM, and the bytes from the SQ are put over it ----
  val maUnsigned = RegNext(respLoad.unsigned)
  val maOther    = RegNext(Mux(waitValid && waitDev, devData, io.dmemRead.data))
  val maFromDc   = RegNext(!(waitValid && waitDev)) && dcache.B
  val maOff      = RegNext(respLoad.addr(2, 0))
  // the word with its bytes in their lanes; the other ports give the bytes from the address on
  val dcData     = if (deep) RegNext(io.dcLoad.data) else io.dcLoad.data // with deepLoad the line came in MT2
  val maWord     = Mux(maFromDc, Mux(maOff(2), dcData(63, 32), dcData(31, 0)), (maOther << (maOff(1, 0) << 3))(31, 0))
  val maFwdHits  = RegNext(
    if (deep) Mux(waitValid, 0.U.asTypeOf(fwdHits), RegNext(fwdHits))
    else if (fh) Mux(waitValid, 0.U.asTypeOf(fwdHits), Mux(lateV, RegNext(fwdHits), fwdHits))
    else fwdHits)
  val maFwdBytes = RegNext(if (deep) RegNext(fwdBytes) else if (fh) Mux(lateV, RegNext(fwdBytes), fwdBytes) else fwdBytes)
  val maMerged   = VecInit((0 until 4).map(b => Mux(maFwdHits(b), maFwdBytes(b), maWord(8 * b + 7, 8 * b)))).asUInt
  val rawWord    = (maMerged >> (maOff(1, 0) << 3))(31, 0)
  val extData = MuxLookup(RegNext(respLoad.size), rawWord)(
    Seq(
      0.U -> Mux(maUnsigned, Cat(0.U(24.W), rawWord(7, 0)), Cat(Fill(24, rawWord(7)), rawWord(7, 0))),
      1.U -> Mux(maUnsigned, Cat(0.U(16.W), rawWord(15, 0)), Cat(Fill(16, rawWord(15)), rawWord(15, 0))),
      2.U -> rawWord
    )
  )

  // the load that got an MSHR got its data: the MSHR may be freed (two cycles later, RSD RW stage)
  // (also one it got in this very lookup, when the SQ had every byte: RSD frees it the same way)
  val allocNow = if (deep) false.B else canStart && !pickDev && io.dcLoad.alloc // with deepLoad it is `own` by MT2
  io.dcLoad.release.valid := respFire && (respLoad.own || allocNow) && dcache.B
  io.dcLoad.release.bits  := Mux(respLoad.own, respLoad.ownId, io.dcLoad.allocId)
  io.loadResp.valid       := respFire
  io.loadResp.bits.robTag := respLoad.robTag
  io.loadResp.bits.prd    := respLoad.prd
  io.loadResp.bits.hasRd  := respLoad.hasRd
  io.loadData             := extData

  // What a load needs to be fetched again: written when it executes, read for the ROB head and for a violation.
  // the load at the ROB head: its entry from the ROB, checked with one tag (D-135: was a search by ROB tag)
  val headIdx = io.robHeadIdx(lqIdxBits - 1, 0)
  val headIs  = lq(headIdx).valid && lq(headIdx).robTag === io.robHeadTag
  val violIdx = Wire(UInt(lqIdxBits.W))
  val restart: Seq[LoadRestart] = {
    val ports = io.loadExec.map { le =>
      val w = Wire(Valid(new LutRamWrite(c.lqEntries, (new LoadRestart).getWidth)))
      val r = Wire(new LoadRestart)
      r.pc      := le.bits.pc
      r.ghSnap  := le.bits.ghSnap
      w.valid     := le.valid
      w.bits.addr := le.bits.idx(lqIdxBits - 1, 0)
      w.bits.data := r.asUInt
      w
    }
    val raddr = Seq(headIdx, if (c.violLate) violIdx else RegNext(violIdx)) // in WB with violLate (D-150), else a cycle later (D-120)
    if (ports.size == 1) LutRam(c.lqEntries, (new LoadRestart).getWidth, raddr, ports.head, clock).map(_.asTypeOf(new LoadRestart))
    else { // only in tests
      val m = Reg(Vec(c.lqEntries, UInt((new LoadRestart).getWidth.W)))
      ports.foreach(w => when(w.valid)(m(w.bits.addr) := w.bits.data))
      raddr.map(a => m(a).asTypeOf(new LoadRestart))
    }
  }
  io.headGh  := restart(0).ghSnap
  private def headLoad(p: LqEntry => Bool): Bool =
    { val e = lq(headIdx); headIs && e.addrValid && !e.done && p(e) }
  io.forwarded := respFire && (if (deep) mt1Fwd && !waitValid else if (fh) lateV && !waitValid else allFwd)
  io.askMissed := { val e = lq(io.askIdx(lqIdxBits - 1, 0)); e.valid && e.robTag === io.askTag && (e.own || e.wConf || e.wFull) }
  io.headMiss := headLoad(e => !e.dev && (e.own || e.wConf || e.wFull))
  io.headDev  := headLoad(e => e.dev)
  for (e <- lq) assert(!(e.valid && e.addrValid) || e.dev === DevPort.isDevice(e.addr), "LQ device bit")
  io.lqFull   := lqCount > (c.lqEntries - c.renameWidth).U
  io.sqFull   := sqCount > (c.sqEntries - c.renameWidth).U

  // ---- Ordering violation: an applied store vs younger loads that already have data ----
  val ordHit = VecInit(lq.map { le => // an applied store is older and overlaps
    VecInit((0 until c.storeIssueWidth).map { p =>
      val st = stg(p)
      // Not gated by the flush: a load that a flushed store overtakes is younger than that store, so the core drops the
      // violation with the same flush, and an older one is found first.
      stgV(p) && AgeTag.isOlder(st.robTag, le.robTag, c.robTagBits) && wordOf(st.addr) === wordOf(le.addr) &&
        (lanes(st.addr, st.size) & lanes(le.addr, le.size)) =/= 0.U
    }).asUInt.orR && le.valid
  })
  def older(a: (Bool, UInt, UInt), b: (Bool, UInt, UInt)): (Bool, UInt, UInt) = { // (valid, index, tag)
    val takeB = b._1 && (!a._1 || AgeTag.isOlder(b._3, a._3, c.robTagBits))
    (a._1 || b._1, Mux(takeB, b._2, a._2), Mux(takeB, b._3, a._3))
  }
  def oldest(x: Seq[(Bool, UInt, UInt)]): (Bool, UInt, UInt) =
    if (x.size == 1) x.head else older(oldest(x.take(x.size / 2)), oldest(x.drop(x.size / 2)))
  // The load that gets its data in this cycle is known late, so it is compared last.
  if (deep) mt1Ord := ordHit(pickIdx)
  if (fh) lateOrd := ordHit(pickIdx)
  val respOrd  = ordHit(respIdx) || (if (deep) mt1Ord && !waitValid else if (fh) lateV && lateOrd && !waitValid else false.B)
  val viol = if (!c.violLate) {
    val violDone = oldest(lq.zipWithIndex.map { case (le, i) => (ordHit(i) && le.done, i.U(lqIdxBits.W), le.robTag) })
    older(violDone, (respFire && respOrd && !respLoad.done, respIdx, respLoad.robTag))
  } else {
    // violLate (D-150): the compares of MT are registered into MA, reduced there in four groups, and reduced to the oldest
    // in WB together with the restart RAM read. A load that violated cannot commit in between (the store is older and not
    // complete); one that a flush of MT removed is no longer valid in MA, and the flushes of MA and WB are checked by the core.
    val hitR  = RegNext(VecInit(lq.map(_.done).zip(ordHit).map { case (d, h) => d && h }))
    val respR = RegNext(respFire && respOrd && !respLoad.done, false.B)
    val rIdxR = RegNext(respIdx)
    val rTagR = RegNext(respLoad.robTag)
    val cands = lq.zipWithIndex.map { case (le, i) => (hitR(i) && le.valid, i.U(lqIdxBits.W), le.robTag) }
    val rCand = (respR && lq(rIdxR).valid && lq(rIdxR).robTag === rTagR, rIdxR, rTagR)
    val grpSz = ((c.lqEntries + 3) / 4).max(1)
    val grps  = cands.grouped(grpSz).toSeq.map(oldest)
    val maWin = grps.init :+ older(grps.last, rCand)
    val wbWin = maWin.map { case (v, idx, tag) => (RegNext(v, false.B), RegNext(idx), RegNext(tag)) }
    oldest(wbWin)
  }
  violIdx := viol._2
  io.violation.valid        := viol._1
  io.violation.bits.robTag  := viol._3
  io.violation.bits.pc      := DontCare // in `violationInfo`, a cycle later
  io.violation.bits.ghSnap  := DontCare
  io.violationInfo.pc       := restart(1).pc
  io.violationInfo.ghSnap   := restart(1).ghSnap

  if (pa) {
    val le = io.loadExec(0)
    // with loadFromReg: what `lqStartVec` would say for its entry in the next cycle. A device load starts from the
    // others (as the ROB head); one that waits for an older store's address does too.
    val freshGo = if (!lfr) true.B else !DevPort.isDevice(le.bits.addr) &&
      !(le.bits.mdpWait && anyUnknown && AgeTag.isOlder(unknownTag, le.bits.robTag, c.robTagBits))
    freshV     := le.valid && !killedNow(le.bits.robTag) && freshGo
    fresh.prd      := le.bits.prd
    fresh.hasRd    := le.bits.hasRd
    fresh.unsigned := le.bits.unsigned
    fresh.idx  := le.bits.idx(lqIdxBits - 1, 0)
    fresh.addr := le.bits.addr
    fresh.tag  := le.bits.robTag
    fresh.size := le.bits.size
    fresh.dev  := DevPort.isDevice(le.bits.addr)
    // the others that could start and did not (the fresh one of this cycle is not in the LQ yet)
    val rest = lqStartVec.asUInt & ~Mux(canStart, UIntToOH(pickIdx, c.lqEntries), 0.U)
    val ri   = PriorityEncoder(rest)
    retryV     := rest.orR && (if (lfr) !killedNow(lq(ri).robTag) else true.B)
    retryFirst     := !(le.valid && freshGo) || AgeTag.isOlder(lq(ri).robTag, le.bits.robTag, c.robTagBits)
    retry.prd      := lq(ri).prd
    retry.hasRd    := lq(ri).hasRd
    retry.unsigned := lq(ri).unsigned
    retry.idx  := ri
    retry.addr := lq(ri).addr
    retry.tag  := lq(ri).robTag
    retry.size := lq(ri).size
    retry.dev  := lq(ri).dev
    io.dcLoad.early.next(0) := le.bits.addr
    io.dcLoad.early.next(1) := lq(ri).addr
    io.dcLoad.early.pick0   := useFresh
    if (lfr) {
      val enqM = storeEnqMask.reduce(_ | _)
      def olderRow(tag: UInt): UInt = VecInit(sq.map(e => AgeTag.isOlder(e.robTag, tag, c.robTagBits))).asUInt & ~enqM
      olderRowF := olderRow(le.bits.robTag)
      olderRowR := olderRow(lq(ri).robTag)
      if (wordAhead) {
        // each store written in this cycle is compared once; its result takes the place of its entry's
        def wordRow(addr: UInt): UInt = {
          val eqStg = (0 until c.storeIssueWidth).map(p => wordOf(stg(p).addr) === wordOf(addr))
          VecInit((0 until c.sqEntries).map { i =>
            (0 until c.storeIssueWidth).foldLeft(wordOf(sq(i).addr) === wordOf(addr)) { (e, p) =>
              Mux(applyV(p) && stg(p).idx(sqIdxBits - 1, 0) === i.U, eqStg(p), e)
            }
          }).asUInt
        }
        wordRowF := wordRow(le.bits.addr)
        wordRowR := wordRow(lq(ri).addr)
      }
    }
  }

  // ---- LQ entry updates (later `when`s win) ----
  val allocMask = Wire(Vec(c.renameWidth, UInt(c.lqEntries.W)))
  var lqFree    = ~VecInit(lq.map(_.valid)).asUInt
  for (k <- 0 until c.renameWidth) {
    val want  = io.loadEnq(k).valid
    val oh    = UIntToOH(PriorityEncoder(lqFree), c.lqEntries)
    allocMask(k) := Mux(want, oh, 0.U(c.lqEntries.W))
    io.loadEnqIdx(k) := OHToUInt(oh)
    lqFree        = lqFree & ~allocMask(k)
  }

  for (i <- 0 until c.lqEntries) {
    val allocHits = VecInit((0 until c.renameWidth).map(k => allocMask(k)(i)))
    if (lfrEarly) {
      val newStores = storeEnqMask.reduce(_ | _)
      val kept      = olderUnknown(i) & ~appliedMask & ~newStores
      // a load in slot k of the group sees the group's stores in slots before k
      val rowNew = (0 until c.renameWidth).map { k =>
        Mux(allocMask(k)(i), (unknownV & ~appliedMask) | (0 until k).map(storeEnqMask(_)).foldLeft(0.U(c.sqEntries.W))(_ | _), 0.U)
      }.reduce(_ | _)
      olderUnknown(i) := Mux(allocHits.asUInt.orR && enqGo, rowNew, kept)
    }
    when(allocHits.asUInt.orR && enqGo) {
      val e = Wire(new LqEntry)
      e := 0.U.asTypeOf(new LqEntry)
      e.valid  := true.B
      e.robTag := io.loadEnq(PriorityEncoder(allocHits)).bits
      lq(i) := e
    }
    for (p <- 0 until c.loadIssueWidth) {
      val le = io.loadExec(p)
      // the load's own entry, carried with it (D-135: was a search by ROB tag)
      val mine = le.bits.idx(lqIdxBits - 1, 0) === i.U
      assert(!(le.valid && mine && !killedNow(le.bits.robTag)) || (lq(i).valid && lq(i).robTag === le.bits.robTag),
        "a load that executes with an LQ entry that is not its own")
      when(le.valid && !killedNow(le.bits.robTag) && mine) {
        lq(i).addrValid := true.B
        lq(i).done      := false.B
        lq(i).mdpWait   := le.bits.mdpWait
        lq(i).prd       := le.bits.prd
        lq(i).hasRd     := le.bits.hasRd
        lq(i).addr      := le.bits.addr
        lq(i).dev       := DevPort.isDevice(le.bits.addr)
        lq(i).size      := le.bits.size
        lq(i).unsigned  := le.bits.unsigned
        lq(i).serial    := le.bits.serial
      }
    }
    when(respFire && respIdx === i.U) {
      lq(i).done := true.B
      lq(i).own  := false.B
    }
    // D$ lookup of this entry without data: what to wait for
    if (dcache) when(canStart && !pickDev && pickIdx === i.U && !(if (deep) io.dcLoad.hit else respFire)) {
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
      val cm = io.commit(s)
      // the load's own entry, from the ROB (D-135: was a search by ROB tag)
      val isLd = cm.valid && cm.bits.inst(6, 0) === "b0000011".U && cm.bits.lsqIdx(lqIdxBits - 1, 0) === i.U
      assert(!isLd || (lq(i).valid && lq(i).robTag === cm.bits.robTag), "a committed load whose LQ entry is not its own")
      when(isLd) {
        lq(i).valid := false.B
      }
    }
    when(lq(i).valid && killedNow(lq(i).robTag)) {
      lq(i).valid := false.B
    }
  }
}
