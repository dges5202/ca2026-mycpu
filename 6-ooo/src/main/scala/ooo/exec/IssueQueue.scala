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
  *
  * Entries come from a first-in, first-out free list (D-088, RSD `IssueQueue` / `MultiWidthFreeList`), so a
  * freed entry is reused last. An issued entry returns one cycle after its select. The entries of a flush
  * return `iqReturnWidth` per cycle, in index order, over the whole queue; `renameHold` keeps rename waiting meanwhile.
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
    /** Entries not in the free list: occupied, or on their way back to it. */
    val count      = Output(UInt(log2Ceil(c.iqEntries + 1).W))
    /** Flushed entries are returning to the free list: rename must wait. Starts after the flush cycle. */
    val renameHold = Output(Bool())
    /** For the cycle accounting: ready and not selected. */
    val intLeft    = Output(Bool())
    val loadLeft   = Output(Bool())
  })

  val valids  = RegInit(VecInit(Seq.fill(c.iqEntries)(false.B)))
  val entries = Reg(Vec(c.iqEntries, new MicroOp))

  // Free list. Pointers wrap by themselves, so the size must be a power of two.
  require(isPow2(c.iqEntries) && c.iqEntries >= 2)
  val idxBits   = log2Ceil(c.iqEntries)
  val freeList  = RegInit(VecInit.tabulate(c.iqEntries)(_.U(idxBits.W)))
  val freeHead  = RegInit(0.U(idxBits.W))
  val freeTail  = RegInit(0.U(idxBits.W))
  val freeCount = RegInit(c.iqEntries.U(log2Ceil(c.iqEntries + 1).W))

  // Return of flushed entries: `retCycles` cycles, then one more for RSD's way out of the recovery phase.
  val retWidth  = c.iqReturnWidth // RSD ISSUE_QUEUE_RETURN_INDEX_WIDTH = 2
  require(c.iqEntries % retWidth == 0)
  val retCycles = c.iqEntries / retWidth
  val retLeft   = RegInit(0.U(log2Ceil(retCycles + 2).W))
  val retMask   = RegInit(0.U(c.iqEntries.W)) // flushed entries that are not back yet

  io.count      := c.iqEntries.U - freeCount
  io.renameHold := retLeft =/= 0.U
  io.enqReady   := freeCount >= c.renameWidth.U && !io.flushTag.valid && !io.renameHold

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
  private def left(inClass: MicroOp => Bool): Bool =
    VecInit((0 until c.iqEntries).map(i => readyVec(i) && !issuedAny(i) && inClass(entries(i)))).asUInt.orR
  io.intLeft  := left(_.onIntLane)
  io.loadLeft := left(_.onLoadLane)

  // Allocation: the next entries of the free list, in order.
  val enqSlotMask = Wire(Vec(c.renameWidth, UInt(c.iqEntries.W)))
  var popCount    = 0.U(log2Ceil(c.renameWidth + 1).W)
  for (k <- 0 until c.renameWidth) {
    val doEnq = io.enq(k).valid && io.enqReady
    enqSlotMask(k) := Mux(doEnq, UIntToOH(freeList(freeHead + popCount), c.iqEntries), 0.U(c.iqEntries.W))
    popCount        = popCount + doEnq
  }

  // Release: entries issued in the last cycle, by lane, then returned ones. An entry that is issued and
  // flushed in the same cycle returns with the flushed ones.
  val younger = VecInit((0 until c.iqEntries).map { i =>
    io.flushTag.valid && valids(i) && AgeTag.isOlder(io.flushTag.bits, entries(i).robTag, c.robTagBits)
  }).asUInt
  val retNow  = Wire(Vec(retWidth, UInt(c.iqEntries.W)))
  val retBase = (retCycles + 1).U - retLeft // 0, 1, ... while returning
  for (j <- 0 until retWidth) {
    val sel = VecInit((0 until c.iqEntries).map(i =>
      if (i % retWidth == j) retLeft > 1.U && retBase === (i / retWidth).U else false.B)).asUInt
    retNow(j) := retMask & sel
  }
  val released = pickedMask.map { m =>
    val r = RegInit(0.U(c.iqEntries.W))
    r := m & ~younger
    r
  } ++ retNow

  var pushCount = 0.U(log2Ceil(released.size + 1).W)
  for (m <- released) {
    when(m.orR) { freeList(freeTail + pushCount) := OHToUInt(m) }
    pushCount = pushCount + m.orR
  }
  freeHead  := freeHead + popCount
  freeTail  := freeTail + pushCount
  freeCount := freeCount + pushCount - popCount
  assert(freeCount +& pushCount <= c.iqEntries.U, "IQ entry released twice")

  retMask := (retMask & ~retNow.reduce(_ | _)) | younger
  when(io.flushTag.valid) {
    retLeft := (retCycles + 1).U // an older flush during a return starts over with what is left
  }.elsewhen(io.renameHold) {
    retLeft := retLeft - 1.U
  }

  // Update entries
  for (i <- 0 until c.iqEntries) {
    val isIssued = issuedAny(i)

    // Check if any enq lane targets slot i
    val enqHits = VecInit((0 until c.renameWidth).map(k => enqSlotMask(k)(i)))
    val enqHit  = enqHits.asUInt.orR
    val enqLane = PriorityEncoder(enqHits)

    when(younger(i) || isIssued) {
      valids(i) := false.B
    }.elsewhen(enqHit) {
      valids(i)  := true.B
      entries(i) := io.enq(enqLane).bits
    }
  }
}
