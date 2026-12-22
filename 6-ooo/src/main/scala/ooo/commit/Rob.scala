// SPDX-License-Identifier: MIT
package ooo.commit

import chisel3._
import chisel3.util._
import ooo.common.{AgeTag, CommitRecord, LutRam, LutRamWrite, RasSnapshot, UndoRecord}
import ooo.config.CoreConfig

class RobEnq(implicit c: CoreConfig) extends Bundle {
  val pc        = UInt(32.W)
  val inst      = UInt(32.W)
  val lrd       = UInt(5.W)
  val prd       = UInt(c.prfIdxBits.W)
  val stalePrd  = UInt(c.prfIdxBits.W)
  val hasRd     = Bool()
  val serialize = Bool()
  val exception = Bool()
  val cause     = UInt(5.W)
  val btbMisp   = Bool() // decode corrected its prediction
  val lsqIdx    = UInt(c.lsqIdxBits.W) // its LQ or SQ entry (D-135)
}

class RobComplete(implicit c: CoreConfig) extends Bundle {
  val robTag    = UInt(c.robTagBits.W)
  val exception = Bool()
  val cause     = UInt(5.W)
  val tval      = UInt(32.W) // address or target of a misaligned access or jump (mtval)
  /** A device load that is not serialized: at the head, flush from it and fetch it again (D-092). */
  val refetch   = Bool()
}

/** The part of an entry that changes after rename, or that many entries show at once: flip-flops. */
class RobEntry(implicit c: CoreConfig) extends Bundle {
  val busy      = Bool()
  val decExc    = Bool() // decode found an exception (written by rename only)
  val misp      = Bool() // a branch or jump that execute found mispredicted (counted at commit)
}

/** The exception of the oldest instruction that an execution unit found one for. */
class RobFault(implicit c: CoreConfig) extends Bundle {
  val tag   = UInt(c.robTagBits.W)
  val cause = UInt(5.W)
  val tval  = UInt(32.W)
}

/** In-order ROB with wrap-bit age tags (D-021).
  *
  * What rename writes once ([[RobEnq]]) is in LUT RAM: rename, commit and the undo walk each use consecutive entries, so
  * with one bank for each of them a bank has one write and two reads in a cycle.
  */
class Rob(implicit c: CoreConfig) extends Module {
  require(isPow2(c.robEntries))
  val idxBits = log2Ceil(c.robEntries)
  // int lanes, load lane, mul, div, store lane
  val nCmp    = c.intIssueWidth + c.loadIssueWidth + 2 + c.storeIssueWidth

  val io = IO(new Bundle {
    val enq       = Input(Vec(c.renameWidth, Valid(new RobEnq)))
    /** With `enq`: the RAS after the instruction. */
    val enqRas    = Input(Vec(c.renameWidth, new RasSnapshot))
    /** The RAS that came with the entry `rasIdx`, until another instruction takes the entry. */
    val rasIdx    = Input(UInt(idxBits.W))
    val ras       = Output(new RasSnapshot)
    val enqReady  = Output(Bool())
    val enqTags   = Output(Vec(c.renameWidth, UInt(c.robTagBits.W)))
    val complete  = Input(Vec(nCmp, Valid(new RobComplete)))
    val flushTag  = Input(Valid(UInt(c.robTagBits.W))) // squash strictly younger
    val mispTag   = Input(Valid(UInt(c.robTagBits.W))) // the mispredicted branch being recovered
    val commitMisp = Output(Vec(c.commitWidth, Bool())) // test visibility: this slot commits one
    val commitBtbMisp = Output(Vec(c.commitWidth, Bool())) // this slot commits one that decode corrected
    val commit    = Output(Vec(c.commitWidth, Valid(new CommitRecord)))
    val headTag   = Output(UInt(c.robTagBits.W))
    val empty     = Output(Bool())
    /** The LQ entry of the instruction at the head, if it is a load (D-135). */
    val headLsqIdx = Output(UInt(c.lsqIdxBits.W))
    val headValid = Output(Bool())
    val headPc    = Output(UInt(32.W))
    val headBusy  = Output(Bool())
    val headSerialize = Output(Bool())
    /** For the cycle accounting: every commit slot is used and the next instruction could commit too. */
    val retireMore = Output(Bool())
    val trapValid = Output(Bool())
    val trapPc    = Output(UInt(32.W))
    val trapInst  = Output(UInt(32.W))
    val trapCause = Output(UInt(5.W))
    val trapTag   = Output(UInt(c.robTagBits.W))
    val trapTval  = Output(UInt(32.W)) // from the execution unit that found the exception
    /** Drop the trapping head without commit (D-075); emits undo for its rename if hasRd. */
    val trapDrop  = Input(Bool())
    /** The head is a device load to fetch again (D-092): the core flushes it as a trap (`trapDrop`) and
      * redirects to its pc (`trapPc`), serialized. */
    val refetchValid = Output(Bool())
    val count     = Output(UInt(log2Ceil(c.robEntries + 1).W))
    val undoOut   = Output(Vec(c.renameWidth, new UndoRecord))
    val walkBusy  = Output(Bool())
  })

  val entries  = RegInit(VecInit(Seq.fill(c.robEntries)(0.U.asTypeOf(new RobEntry))))
  val headIdx  = RegInit(0.U(idxBits.W))
  val headWrap = RegInit(false.B)
  val tailIdx  = RegInit(0.U(idxBits.W))
  val tailWrap = RegInit(false.B)

  def mkTag(w: Bool, i: UInt): UInt = AgeTag(w, i, idxBits)
  def usedCount: UInt =
    Mux(headWrap === tailWrap, tailIdx - headIdx, (c.robEntries.U - headIdx) + tailIdx)

  io.count := usedCount
  // An entry is in use when it is between the head and the tail (D-137, as RSD's active list: there is no valid bit in each
  // entry, so a flush moves the tail and touches no entry).
  private def used(i: UInt): Bool = (i - headIdx)(idxBits - 1, 0) < usedCount
  io.empty := headIdx === tailIdx && headWrap === tailWrap // without the subtraction of `usedCount` (D-136)

  // ---- What rename wrote, in banks by the low index bits ----
  private val nBanks   = 1 << log2Ceil(c.renameWidth max c.commitWidth)
  private val bankBits = log2Ceil(nBanks)
  private val rowBits  = idxBits - bankBits
  require(rowBits > 0)
  private def bankOf(i: UInt): UInt = if (bankBits == 0) 0.U(1.W) else i(bankBits - 1, 0)
  private def rowOf(i: UInt): UInt  = i(idxBits - 1, bankBits)
  private val bankWr     = Wire(Vec(nBanks, Valid(new LutRamWrite(1 << rowBits, (new RobEnq).getWidth))))
  private val rasWr      = Wire(Vec(nBanks, Valid(new LutRamWrite(1 << rowBits, (new RasSnapshot).getWidth))))
  io.ras := VecInit(rasWr.map(w => LutRam(1 << rowBits, (new RasSnapshot).getWidth, Seq(rowOf(io.rasIdx)), w, clock).head))(
    bankOf(io.rasIdx)).asTypeOf(new RasSnapshot)
  private val walkFrom   = Wire(UInt(idxBits.W)) // the lowest entry that the walk reads
  private val bankRd     = (0 until nBanks).map { b =>
    // the entry of bank b among the nBanks entries from `from`
    def row(from: UInt): UInt = if (bankBits == 0) from else rowOf(from) +% (b.U < bankOf(from)).asUInt
    LutRam(1 << rowBits, (new RobEnq).getWidth, Seq(row(headIdx), row(walkFrom)), bankWr(b), clock)
  }
  private val headBanks = VecInit(bankRd.map(_(0).asTypeOf(new RobEnq)))
  private val walkBanks = VecInit(bankRd.map(_(1).asTypeOf(new RobEnq)))

  val walking  = RegInit(false.B)
  val walkPtr  = RegInit(0.U(c.robTagBits.W)) // tags, not indices: a trap at the head of a full ROB undoes every entry
  val walkStop = RegInit(0.U(c.robTagBits.W))

  val nEnq = PopCount(VecInit(io.enq.map(_.valid)).asUInt)
  // Ready ignores this-cycle nEnq (avoids FE stall ↔ enq.valid combinational loop).
  io.enqReady :=
    usedCount <= (c.robEntries - c.renameWidth).U && !io.flushTag.valid && !walking
  io.walkBusy := walking

  // ---- Allocate (combinational tag preview; write when ready) ----
  val allocIdxs  = Wire(Vec(c.renameWidth, UInt(idxBits.W)))
  val allocWraps = Wire(Vec(c.renameWidth, Bool()))
  var aIdx  = tailIdx
  var aWrap = tailWrap
  for (i <- 0 until c.renameWidth) {
    allocIdxs(i)  := aIdx
    allocWraps(i) := aWrap
    io.enqTags(i) := mkTag(aWrap, aIdx)
    when(io.enq(i).valid && io.enqReady) {
      val e = Wire(new RobEntry)
      e := 0.U.asTypeOf(new RobEntry)
      // Decode-time traps (ecall/ebreak) are already "complete" and wait at head (D-075).
      e.busy      := !io.enq(i).bits.exception
      e.decExc    := io.enq(i).bits.exception
      entries(aIdx) := e
    }
    val step = io.enq(i).valid && io.enqReady
    val nI   = aIdx + 1.U
    aWrap = Mux(step && nI === 0.U, !aWrap, aWrap)
    aIdx  = Mux(step, nI, aIdx)
  }
  for (b <- 0 until nBanks) {
    val sel = VecInit((0 until c.renameWidth).map(i => io.enq(i).valid && io.enqReady && bankOf(allocIdxs(i)) === b.U))
    bankWr(b).valid     := sel.asUInt.orR
    bankWr(b).bits.addr := Mux1H(sel, allocIdxs.map(rowOf))
    bankWr(b).bits.data := Mux1H(sel, io.enq.map(_.bits.asUInt))
    rasWr(b).valid      := bankWr(b).valid
    rasWr(b).bits.addr  := bankWr(b).bits.addr
    rasWr(b).bits.data  := Mux1H(sel, io.enqRas.map(_.asUInt))
  }
  when(io.enqReady && nEnq =/= 0.U) {
    tailIdx  := aIdx
    tailWrap := aWrap
  }

  // ---- Complete ----
  for (p <- 0 until nCmp) {
    when(io.complete(p).valid) {
      val idx = AgeTag.index(io.complete(p).bits.robTag, c.robTagBits)
      when(used(idx)) {
        entries(idx).busy := false.B
      }
    }
  }

  // Only the exception that reaches the head is reported, so one register is enough: the oldest one found.
  val fault  = Reg(new RobFault)
  val faultV = RegInit(false.B)
  private def live(tag: UInt): Bool = !(io.flushTag.valid && AgeTag.isOlder(io.flushTag.bits, tag, c.robTagBits)) && !io.trapDrop
  // The flush is applied to the oldest one only (D-120: it was on the slowest path before the age comparisons). The same:
  // a flush removes an instruction with everything younger, so if the oldest is removed, so are the others.
  private val faults = (faultV, fault) +: io.complete.map { p =>
    val f = Wire(new RobFault)
    f.tag   := p.bits.robTag
    f.cause := p.bits.cause
    f.tval  := p.bits.tval
    (p.valid && p.bits.exception && used(AgeTag.index(p.bits.robTag, c.robTagBits)), f)
  }
  // The oldest of a few candidates with every pair compared at once, instead of a chain of compares: the same answer
  // as reducing from the left (on equal tags the later one wins), with one compare on the path instead of one for each.
  private def oldest[T <: Data](cs: Seq[(Bool, T)], tag: T => UInt): (Bool, T) = {
    val n   = cs.size
    val win = VecInit((0 until n).map { i =>
      val (vi, xi) = cs(i)
      vi && (0 until n).filter(_ != i).map { j =>
        val (vj, xj) = cs(j)
        if (j < i) !(vj && AgeTag.isOlder(tag(xj), tag(xi), c.robTagBits))
        else !(vj && !AgeTag.isOlder(tag(xi), tag(xj), c.robTagBits))
      }.foldLeft(true.B)(_ && _)
    })
    (VecInit(cs.map(_._1)).asUInt.orR, Mux1H(win, cs.map(_._2)))
  }
  private val oldestFault = oldest[RobFault](faults, _.tag)
  faultV := oldestFault._1 && live(oldestFault._2.tag)
  fault  := oldestFault._2
  // The same for the oldest device load to fetch again (D-092). Only the oldest one matters: commit stops at it.
  val refV   = RegInit(false.B)
  val refTag = Reg(UInt(c.robTagBits.W))
  private val refs = (refV, refTag) +: io.complete.map(p =>
    (p.valid && p.bits.refetch && used(AgeTag.index(p.bits.robTag, c.robTagBits)), p.bits.robTag))
  private val oldestRef = oldest[UInt](refs, x => x)
  refV   := oldestRef._1 && live(oldestRef._2)
  refTag := oldestRef._2
  // An entry with an exception (from decode, or the oldest from execute) or to fetch again
  private def excAt(e: RobEntry, tag: UInt): Bool = e.decExc || faultV && fault.tag === tag
  private def refAt(tag: UInt): Bool = refV && refTag === tag

  when(io.mispTag.valid)(entries(AgeTag.index(io.mispTag.bits, c.robTagBits)).misp := true.B)

  val headTag = mkTag(headWrap, headIdx)

  // ---- Flush strictly younger than flushTag; retarget tail to flush+1 & start ROB-walk undo ----
  for (k <- 0 until c.renameWidth) {
    io.undoOut(k) := 0.U.asTypeOf(new UndoRecord)
  }

  when(io.flushTag.valid) {
    val fIdx  = AgeTag.index(io.flushTag.bits, c.robTagBits)
    val fWrap = AgeTag.wrapBit(io.flushTag.bits, c.robTagBits)
    val nTail     = fIdx + 1.U
    val nTailWrap = Mux(nTail === 0.U, !fWrap, fWrap)
    tailIdx  := nTail
    tailWrap := nTailWrap
    // A second flush while an earlier ROB-walk is still undoing (two mispredicts in consecutive
    // cycles) must keep that walk's pointer: entries between walkPtr and the old tail are not yet
    // undone. Restarting from tailIdx skipped them (rename map and free list corrupted).
    // The walk of a trap ends with the trapping head (`trapDrop`): undone before the younger entries, it left the rename
    // map at a freed register when one of them had the same destination.
    val stop = Mux(io.trapDrop, headTag, mkTag(nTailWrap, nTail))
    when(walking) {
      walkStop := stop
    }.elsewhen(mkTag(tailWrap, tailIdx) =/= stop) {
      walking  := true.B
      walkPtr  := mkTag(tailWrap, tailIdx)
      walkStop := stop
    }
  }
  walkFrom := AgeTag.index(walkPtr, c.robTagBits) - c.renameWidth.U
  when(!io.flushTag.valid && walking) {
    var cur = walkPtr
    for (k <- 0 until c.renameWidth) {
      val more = cur =/= walkStop
      val prev = cur - 1.U
      val e    = walkBanks(bankOf(AgeTag.index(walkPtr, c.robTagBits) - (k + 1).U))
      io.undoOut(k).valid    := more && e.hasRd
      io.undoOut(k).lrd      := e.lrd
      io.undoOut(k).stalePrd := e.stalePrd
      io.undoOut(k).prd      := e.prd
      cur = Mux(more, prev, cur)
    }
    walkPtr := cur
    when(cur === walkStop) {
      walking := false.B
    }
  }

  // ---- Commit ----
  val headE     = entries(headIdx)
  val headP     = headBanks(bankOf(headIdx))
  val headV     = !io.empty
  val headExc   = excAt(headE, headTag)
  val headRef   = refAt(headTag)
  val headReady = headV && !headE.busy

  io.headTag   := headTag
  io.headLsqIdx := headP.lsqIdx
  io.headValid := headV
  io.headPc    := headP.pc
  io.headBusy  := headV && headE.busy
  io.headSerialize := headP.serialize

  // Do not gate on flushTag: Core drives flush from trapValid (would comb-loop).
  // A trap or refetch at the head flushes a cycle after it is seen (D-136, `lateTrap`; RSD recovers a cycle after commit):
  // the head index, the entry and its exception bit were before the age compare in every entry of every queue. The
  // entry stays at the head until it is dropped (it does not commit), so the decision of the last cycle still holds; one
  // that is not taken (refetch behind a recovery) is seen again.
  private val trapNow = headReady && headExc
  private val refNow  = headReady && headRef && !headExc
  io.trapValid    := (if (c.lateTrap) RegNext(trapNow && !io.trapDrop, false.B) else trapNow)
  io.refetchValid := (if (c.lateTrap) RegNext(refNow && !io.trapDrop, false.B) else refNow)
  io.trapPc    := headP.pc
  io.trapInst  := headP.inst
  private val fromExec = faultV && fault.tag === headTag // else decode found it
  io.trapCause := Mux(fromExec, fault.cause, headP.cause)
  io.trapTag   := headTag
  io.trapTval  := Mux(fromExec, fault.tval, 0.U)

  val commitV = Wire(Vec(c.commitWidth, Bool()))
  val commitB = Wire(Vec(c.commitWidth, new CommitRecord))
  for (i <- 0 until c.commitWidth) {
    commitV(i) := false.B
    commitB(i) := 0.U.asTypeOf(new CommitRecord)
  }

  def fillCommit(slot: Int, e: RobEnq, tag: UInt): Unit = {
    commitV(slot)           := true.B
    commitB(slot).valid     := true.B
    commitB(slot).pc        := e.pc
    commitB(slot).inst      := e.inst
    commitB(slot).robTag    := tag
    commitB(slot).lrd       := e.lrd
    commitB(slot).prd       := e.prd
    commitB(slot).freeStale := e.hasRd
    commitB(slot).stalePrd  := e.stalePrd
    commitB(slot).lsqIdx    := e.lsqIdx
  }

  val s0 = headReady && !headExc && !headRef && !io.flushTag.valid && !io.trapDrop
  when(s0) {
    fillCommit(0, headP, headTag)
  }

  // Each further slot follows the one before it; nothing leaves together with a serialized instruction before it.
  var lastV    = s0
  var lastP    = headP
  var lastIdx  = headIdx
  var lastWrap = headWrap
  for (i <- 1 until c.commitWidth) {
    val idx  = lastIdx + 1.U
    val wrap = Mux(idx === 0.U, !lastWrap, lastWrap)
    val e    = entries(idx)
    val p    = headBanks(bankOf(idx))
    val t    = mkTag(wrap, idx)
    val v    = lastV && !lastP.serialize && used(idx) && !e.busy && !excAt(e, t) && !refAt(t)
    when(v) {
      fillCommit(i, p, mkTag(wrap, idx))
    }
    lastV    = v
    lastP    = p
    lastIdx  = idx
    lastWrap = wrap
  }

  for (i <- 0 until c.commitWidth) {
    io.commit(i).valid := commitV(i)
    io.commit(i).bits  := commitB(i)
    io.commitMisp(i)   := commitV(i) && entries(headIdx + i.U).misp
    io.commitBtbMisp(i) := commitV(i) && headBanks(bankOf(headIdx + i.U)).btbMisp
  }

  private val afterI = headIdx + c.commitWidth.U
  private val afterT = headTag + c.commitWidth.U
  private val afterE = entries(afterI)
  io.retireMore := commitV.asUInt.andR && used(afterI) && !afterE.busy &&
    !excAt(afterE, afterT) && !refAt(afterT)
  val nCommit = PopCount(commitV.asUInt)
  when(nCommit =/= 0.U && !io.flushTag.valid && !io.trapDrop) {
    val nh = headIdx + nCommit
    headIdx  := nh
    headWrap := Mux(nh < headIdx, !headWrap, headWrap)
  }

  // Drop the trapping head without retiring it. It comes with the flush of everything younger, whose walk undoes its
  // rename last.
  assert(!io.trapDrop || (io.flushTag.valid && io.flushTag.bits === headTag), "a trap that does not flush from the head")
  when(io.trapDrop && headV) {
    val nh = headIdx + 1.U
    headIdx  := nh
    headWrap := Mux(nh === 0.U, !headWrap, headWrap)
  }
}
