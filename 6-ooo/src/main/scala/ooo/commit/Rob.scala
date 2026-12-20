// SPDX-License-Identifier: MIT
package ooo.commit

import chisel3._
import chisel3.util._
import ooo.common.{AgeTag, CommitRecord, UndoRecord}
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
}

class RobComplete(implicit c: CoreConfig) extends Bundle {
  val robTag    = UInt(c.robTagBits.W)
  val exception = Bool()
  val cause     = UInt(5.W)
  val tval      = UInt(32.W) // address or target of a misaligned access or jump (mtval)
  /** A device load that is not serialized: at the head, flush from it and fetch it again (D-092). */
  val refetch   = Bool()
}

class RobEntry(implicit c: CoreConfig) extends Bundle {
  val valid     = Bool()
  val busy      = Bool()
  val pc        = UInt(32.W)
  val inst      = UInt(32.W)
  val lrd       = UInt(5.W)
  val prd       = UInt(c.prfIdxBits.W)
  val stalePrd  = UInt(c.prfIdxBits.W)
  val hasRd     = Bool()
  val serialize = Bool()
  val exception = Bool()
  val cause     = UInt(5.W)
  val tval      = UInt(32.W)
  val refetch   = Bool() // device load to fetch again, serialized (D-092)
  val btbMisp   = Bool()
  val misp      = Bool() // a branch or jump that execute found mispredicted (counted at commit)
  val wrap      = Bool()
}

/** In-order ROB with wrap-bit age tags (D-021). */
class Rob(implicit c: CoreConfig) extends Module {
  require(isPow2(c.robEntries))
  val idxBits = log2Ceil(c.robEntries)
  // int lanes, load lane, mul, div, store lane
  val nCmp    = c.intIssueWidth + c.loadIssueWidth + 2 + c.storeIssueWidth

  val io = IO(new Bundle {
    val enq       = Input(Vec(c.renameWidth, Valid(new RobEnq)))
    val enqReady  = Output(Bool())
    val enqTags   = Output(Vec(c.renameWidth, UInt(c.robTagBits.W)))
    val complete  = Input(Vec(nCmp, Valid(new RobComplete)))
    val flushTag  = Input(Valid(UInt(c.robTagBits.W))) // squash strictly younger
    val mispTag   = Input(Valid(UInt(c.robTagBits.W))) // the mispredicted branch being recovered
    val commitMisp = Output(Vec(c.commitWidth, Bool())) // test visibility: this slot commits one
    val commitBtbMisp = Output(Vec(c.commitWidth, Bool())) // this slot commits one that decode corrected
    val commit    = Output(Vec(c.commitWidth, Valid(new CommitRecord)))
    val headTag   = Output(UInt(c.robTagBits.W))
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
      e.valid     := true.B
      // Decode-time traps (ecall/ebreak) are already "complete" and wait at head (D-075).
      e.busy      := !io.enq(i).bits.exception
      e.pc        := io.enq(i).bits.pc
      e.inst      := io.enq(i).bits.inst
      e.lrd       := io.enq(i).bits.lrd
      e.prd       := io.enq(i).bits.prd
      e.stalePrd  := io.enq(i).bits.stalePrd
      e.hasRd     := io.enq(i).bits.hasRd
      e.serialize := io.enq(i).bits.serialize
      e.exception := io.enq(i).bits.exception
      e.cause     := io.enq(i).bits.cause
      e.btbMisp   := io.enq(i).bits.btbMisp
      e.wrap      := aWrap
      entries(aIdx) := e
    }
    val step = io.enq(i).valid && io.enqReady
    val nI   = aIdx + 1.U
    aWrap = Mux(step && nI === 0.U, !aWrap, aWrap)
    aIdx  = Mux(step, nI, aIdx)
  }
  when(io.enqReady && nEnq =/= 0.U) {
    tailIdx  := aIdx
    tailWrap := aWrap
  }

  // ---- Complete ----
  for (p <- 0 until nCmp) {
    when(io.complete(p).valid) {
      val idx = AgeTag.index(io.complete(p).bits.robTag, c.robTagBits)
      when(entries(idx).valid) {
        entries(idx).busy := false.B
        when(io.complete(p).bits.refetch) {
          entries(idx).refetch := true.B
        }
        when(io.complete(p).bits.exception) {
          entries(idx).exception := true.B
          entries(idx).cause     := io.complete(p).bits.cause
          entries(idx).tval      := io.complete(p).bits.tval
        }
      }
    }
  }

  when(io.mispTag.valid)(entries(AgeTag.index(io.mispTag.bits, c.robTagBits)).misp := true.B)

  val headTag = mkTag(headWrap, headIdx)

  // ---- Flush strictly younger than flushTag; retarget tail to flush+1 & start ROB-walk undo ----
  for (k <- 0 until c.renameWidth) {
    io.undoOut(k) := 0.U.asTypeOf(new UndoRecord)
  }

  when(io.flushTag.valid) {
    val fIdx  = AgeTag.index(io.flushTag.bits, c.robTagBits)
    val fWrap = AgeTag.wrapBit(io.flushTag.bits, c.robTagBits)
    for (i <- 0 until c.robEntries) {
      val t = mkTag(entries(i).wrap, i.U)
      when(entries(i).valid && AgeTag.isOlder(io.flushTag.bits, t, c.robTagBits)) {
        entries(i).valid := false.B
      }
    }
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
  }.elsewhen(walking) {
    var cur = walkPtr
    for (k <- 0 until c.renameWidth) {
      val more = cur =/= walkStop
      val prev = cur - 1.U
      val e    = entries(AgeTag.index(prev, c.robTagBits))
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
  val headReady = headE.valid && !headE.busy

  io.headTag   := headTag
  io.headValid := headE.valid
  io.headPc    := headE.pc
  io.headBusy  := headE.valid && headE.busy
  io.headSerialize := headE.serialize

  // Do not gate on flushTag: Core drives flush from trapValid (would comb-loop).
  io.trapValid := headReady && headE.exception
  io.refetchValid := headReady && headE.refetch && !headE.exception
  io.trapPc    := headE.pc
  io.trapInst  := headE.inst
  io.trapCause := headE.cause
  io.trapTag   := headTag
  io.trapTval  := headE.tval

  val commitV = Wire(Vec(c.commitWidth, Bool()))
  val commitB = Wire(Vec(c.commitWidth, new CommitRecord))
  for (i <- 0 until c.commitWidth) {
    commitV(i) := false.B
    commitB(i) := 0.U.asTypeOf(new CommitRecord)
  }

  def fillCommit(slot: Int, e: RobEntry, tag: UInt): Unit = {
    commitV(slot)           := true.B
    commitB(slot).valid     := true.B
    commitB(slot).pc        := e.pc
    commitB(slot).inst      := e.inst
    commitB(slot).robTag    := tag
    commitB(slot).lrd       := e.lrd
    commitB(slot).prd       := e.prd
    commitB(slot).freeStale := e.hasRd
    commitB(slot).stalePrd  := e.stalePrd
  }

  val s0 = headReady && !headE.exception && !headE.refetch && !io.flushTag.valid && !io.trapDrop
  when(s0) {
    fillCommit(0, headE, headTag)
  }

  // Each further slot follows the one before it; nothing leaves together with a serialized instruction before it.
  var lastV    = s0
  var lastE    = headE
  var lastIdx  = headIdx
  var lastWrap = headWrap
  for (i <- 1 until c.commitWidth) {
    val idx  = lastIdx + 1.U
    val wrap = Mux(idx === 0.U, !lastWrap, lastWrap)
    val e    = entries(idx)
    val v    = lastV && !lastE.serialize && e.valid && !e.busy && !e.exception && !e.refetch
    when(v) {
      fillCommit(i, e, mkTag(wrap, idx))
    }
    lastV    = v
    lastE    = e
    lastIdx  = idx
    lastWrap = wrap
  }

  for (i <- 0 until c.commitWidth) {
    io.commit(i).valid := commitV(i)
    io.commit(i).bits  := commitB(i)
    io.commitMisp(i)   := commitV(i) && entries(headIdx + i.U).misp
    io.commitBtbMisp(i) := commitV(i) && entries(headIdx + i.U).btbMisp
  }

  private val afterE = entries(headIdx + c.commitWidth.U)
  io.retireMore := commitV.asUInt.andR && afterE.valid && !afterE.busy && !afterE.exception && !afterE.refetch
  val nCommit = PopCount(commitV.asUInt)
  when(nCommit =/= 0.U && !io.flushTag.valid && !io.trapDrop) {
    for (i <- 0 until c.commitWidth) {
      when(commitV(i)) {
        entries(AgeTag.index(commitB(i).robTag, c.robTagBits)).valid := false.B
      }
    }
    val nh = headIdx + nCommit
    headIdx  := nh
    headWrap := Mux(nh < headIdx, !headWrap, headWrap)
  }

  // Drop the trapping head without retiring it. It comes with the flush of everything younger, whose walk undoes its
  // rename last.
  assert(!io.trapDrop || (io.flushTag.valid && io.flushTag.bits === headTag), "a trap that does not flush from the head")
  when(io.trapDrop && headE.valid) {
    entries(headIdx).valid := false.B
    val nh = headIdx + 1.U
    headIdx  := nh
    headWrap := Mux(nh === 0.U, !headWrap, headWrap)
  }
}
