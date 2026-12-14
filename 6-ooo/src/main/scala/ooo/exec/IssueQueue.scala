// SPDX-License-Identifier: MIT
package ooo.exec

import chisel3._
import chisel3.util._
import ooo.common.{AgeTag, MicroOp}
import ooo.config.CoreConfig

/** Parameterized unified Issue Queue (wakeup from PRF readyMask, age-tag flush).
  *
  * One select per class, as RSD `SelectLogic`: int (`intIssueWidth` grants), complex, load, store.
  * `issue` is indexed by lane (`CoreConfig.complexLane` and so on).
  *
  * Select policy "rsdInterleaved" (D-023, RSD `InterleavedPicker`): with G grants, grant g looks only at
  * the entries g, g + G, g + 2G, ... and takes the lowest index. Two ready uops in entries of the same
  * group therefore do not issue together, even if another grant finds nothing.
  */
class IssueQueue(implicit c: CoreConfig) extends Module {
  require(
    c.selectPolicy == "rsdInterleaved",
    s"selectPolicy ${c.selectPolicy}: no RTL yet, oldest-first is reserved for the student (D-086)"
  )

  val io = IO(new Bundle {
    val enq        = Input(Vec(c.renameWidth, Valid(new MicroOp)))
    val enqReady   = Output(Bool())
    val readyMask  = Input(UInt(c.physRegs.W))
    val issue      = Output(Vec(c.issueWidth, Valid(new MicroOp)))
    val flushTag   = Input(Valid(UInt(c.robTagBits.W)))
    val divReady   = Input(Bool()) // divider idle (state only, no flush term)
    /** Serialize ops (CSR/mret/wfi/fence) may issue only at ROB head (D-075). */
    val robHeadTag = Input(UInt(c.robTagBits.W))
    /** Issue nothing: the replay queue issues, or is almost full (ADR-0006). Register-driven. */
    val issueBlock = Input(Bool())
    val count      = Output(UInt(log2Ceil(c.iqEntries + 1).W))
  })

  val valids  = RegInit(VecInit(Seq.fill(c.iqEntries)(false.B)))
  val entries = Reg(Vec(c.iqEntries, new MicroOp))

  val usedCount = PopCount(valids)
  io.count    := usedCount
  io.enqReady := (usedCount <= (c.iqEntries - c.renameWidth).U) && !io.flushTag.valid

  // Readiness per entry
  val readyVec = VecInit((0 until c.iqEntries).map { i =>
    val e   = entries(i)
    val r1  = !e.hasRs1 || e.prs1 === 0.U || io.readyMask(e.prs1)
    val r2  = !e.hasRs2 || e.prs2 === 0.U || io.readyMask(e.prs2)
    val atHead = !e.serialize || e.robTag === io.robHeadTag
    valids(i) && r1 && r2 && atHead && !io.issueBlock
  })

  // Select: one picker per class. The classes are disjoint, so the pickers do not interact.
  val pickedMask = Wire(Vec(c.issueWidth, UInt(c.iqEntries.W)))
  def pick(firstLane: Int, grants: Int, inClass: MicroOp => Bool): Unit = {
    for (g <- 0 until grants) {
      val lane = firstLane + g
      val req  = VecInit((0 until c.iqEntries).map { i =>
        if (i % grants == g) readyVec(i) && inClass(entries(i)) else false.B
      }).asUInt
      val idx = PriorityEncoder(req)
      pickedMask(lane)     := Mux(req.orR, UIntToOH(idx, c.iqEntries), 0.U(c.iqEntries.W))
      io.issue(lane).valid := req.orR
      io.issue(lane).bits  := entries(idx)
    }
  }
  pick(0, c.intIssueWidth, _.onIntLane)
  // Divides additionally wait until the divider is idle (D-059).
  pick(c.complexLane, c.complexIssueWidth, u => u.isComplex && (io.divReady || !u.isDivOp))
  pick(c.loadLane, c.loadIssueWidth, _.onLoadLane)
  pick(c.storeLane, c.storeIssueWidth, _.isStore)
  val issuedAny = pickedMask.reduce(_ | _)

  // Free slot selection for enq (up to renameWidth)
  val enqSlotMask = Wire(Vec(c.renameWidth, UInt(c.iqEntries.W)))
  var freeMask    = ~valids.asUInt
  for (k <- 0 until c.renameWidth) {
    val doEnq  = io.enq(k).valid && io.enqReady
    val idx    = PriorityEncoder(freeMask)
    val oneHot = UIntToOH(idx, c.iqEntries)
    enqSlotMask(k) := Mux(doEnq, oneHot, 0.U(c.iqEntries.W))
    freeMask        = freeMask & ~enqSlotMask(k)
  }

  // Update entries
  for (i <- 0 until c.iqEntries) {
    val isYounger = io.flushTag.valid && valids(i) && AgeTag.isOlder(io.flushTag.bits, entries(i).robTag, c.robTagBits)
    val isIssued  = issuedAny(i)

    // Check if any enq lane targets slot i
    val enqHits = VecInit((0 until c.renameWidth).map(k => enqSlotMask(k)(i)))
    val enqHit  = enqHits.asUInt.orR
    val enqLane = PriorityEncoder(enqHits)

    when(isYounger || isIssued) {
      valids(i) := false.B
    }.elsewhen(enqHit) {
      valids(i)  := true.B
      entries(i) := io.enq(enqLane).bits
    }
  }
}
