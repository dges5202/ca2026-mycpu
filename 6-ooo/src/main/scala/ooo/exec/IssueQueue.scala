// SPDX-License-Identifier: MIT
package ooo.exec

import chisel3._
import chisel3.util._
import ooo.common.{AgeTag, MicroOp}
import ooo.config.CoreConfig

/** Parameterized Issue Queue (wakeup from PRF readyMask + same-cycle wbTags,
  * multi-port priority select, age-tag flush).
  */
class IssueQueue(val issuePorts: Int = 2)(implicit c: CoreConfig) extends Module {
  val io = IO(new Bundle {
    val enq        = Input(Vec(c.renameWidth, Valid(new MicroOp)))
    val enqReady   = Output(Bool())
    val readyMask  = Input(UInt(c.physRegs.W))
    val issue      = Output(Vec(issuePorts, Valid(new MicroOp)))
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

  // Select up to issuePorts ready entries
  val pickedMask = Wire(Vec(issuePorts, UInt(c.iqEntries.W)))
  var availMask  = readyVec.asUInt
  // Complex (RV32M) ops may only issue on port 0 (complexIssueWidth = 1, D-058).
  // Divides additionally wait until the divider is idle (D-059).
  val complexMask = VecInit((0 until c.iqEntries).map(i => entries(i).isComplex)).asUInt
  val divMask     = VecInit((0 until c.iqEntries).map(i => entries(i).isDivOp)).asUInt
  val divBlock    = Mux(io.divReady, 0.U(c.iqEntries.W), divMask)
  for (p <- 0 until issuePorts) {
    val cand   = if (p == 0) availMask & ~divBlock else availMask & ~complexMask
    val hasAny = cand.orR
    val idx    = PriorityEncoder(cand)
    val oneHot = UIntToOH(idx, c.iqEntries)
    pickedMask(p)     := Mux(hasAny, oneHot, 0.U(c.iqEntries.W))
    io.issue(p).valid := hasAny
    io.issue(p).bits  := entries(idx)
    availMask          = availMask & ~pickedMask(p)
  }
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
