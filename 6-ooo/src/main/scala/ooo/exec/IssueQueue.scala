// SPDX-License-Identifier: MIT
package ooo.exec

import chisel3._
import chisel3.util._
import ooo.common.{AgeTag, LutRamWrite, MicroOp, MultiWriteRam}
import ooo.config.CoreConfig

/** What the select logic looks at in every entry, in flip-flops; the whole uop is in LUT RAM and only read when it issues. */
class IqEntry(implicit c: CoreConfig) extends Bundle {
  val robTag    = UInt(c.robTagBits.W)
  val prs1      = UInt(c.prfIdxBits.W)
  val prs2      = UInt(c.prfIdxBits.W)
  val waitRs1   = Bool() // has a source register that is not x0
  val waitRs2   = Bool()
  val serialize = Bool()
  val onIntLane = Bool()
  val isComplex = Bool()
  val isDivOp   = Bool()
  val onLoadLane = Bool()
  val isStore   = Bool()
  // What the wakeup of the dependents needs (IqWake), so that it does not wait for the read of the uop (D-142).
  val hasRd     = Bool()
  val prd       = UInt(c.prfIdxBits.W)
  val mdpWait   = Bool()
  val rdy1      = Bool()
  val rdy2      = Bool()
}

/** The fields of an issuing uop that wake its dependents, chosen from the entries' flip-flops by the select (D-142). */
class IqWake(implicit c: CoreConfig) extends Bundle {
  val hasRd     = Bool()
  val prd       = UInt(c.prfIdxBits.W)
  val robTag    = UInt(c.robTagBits.W)
  val serialize = Bool()
  val mdpWait   = Bool()
  val isDivOp   = Bool()
}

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
  *
  * A flush kills every uop of `enq` (they are younger than anything that can flush, D-148). So the entries and the uop
  * RAM are written from `enq` alone, and the flush only keeps the valid bits clear and the free list where it was:
  * the entries written then are free and are written again when they are taken.
  */
class IssueQueue(val readySetPorts: Int = 1)(implicit c: CoreConfig) extends Module {
  require(
    c.selectPolicy == "rsdInterleaved" || c.selectPolicy == "oldestInterleaved" || c.selectPolicy == "oldestFirst",
    s"selectPolicy ${c.selectPolicy}: unknown (D-140)"
  )

  val io = IO(new Bundle {
    val enq        = Input(Vec(c.renameWidth, Valid(new MicroOp)))
    val enqReady   = Output(Bool())
    val readyMask  = Input(UInt(c.physRegs.W))
    /** The PRF's `readySet` and `allocClear` of this cycle (D-155): `readyMask` in the next cycle is
      * `readyMask & ~allocClear | readySet`. `allocClear` is the prd of the uops of `enq` in the same cycle. */
    val readySet   = Input(Vec(readySetPorts, Valid(UInt(c.prfIdxBits.W))))
    val allocClear = Input(Vec(c.renameWidth, Valid(UInt(c.prfIdxBits.W))))
    /** `valid` in SC (with `wake`); `bits` in IS, a cycle later, read from the uop RAM at `RegNext(issueIdx)` (D-151). */
    val issue      = Output(Vec(c.issueWidth, Valid(new MicroOp)))
    /** The wakeup fields of `issue` (valid with it), from the entries and not from the uop RAM (D-142). */
    val wake       = Output(Vec(c.issueWidth, new IqWake))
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
  val entries = Reg(Vec(c.iqEntries, new IqEntry))
  val useAge = c.selectPolicy != "rsdInterleaved"
  val ageMatrix =
    if(useAge) Seq.tabulate(c.iqEntries)(i => Seq.tabulate(c.iqEntries)(j => if (i > j) Some(RegInit(false.B)) else None))
    else Seq.empty

  def isolder(a: Int, b: Int): Bool = {
    if (a > b) {
      ageMatrix(a)(b).get
    } else if (a < b) {
      !ageMatrix(b)(a).get
    } else {
      false.B
    }
  }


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
  io.renameHold := (if (c.iqRenameHold) retLeft =/= 0.U else false.B)
  io.enqReady   := freeCount >= c.renameWidth.U && !io.renameHold

  // Readiness per entry
  val readyVec = VecInit((0 until c.iqEntries).map { i =>
    val e   = entries(i)
    val r1  = e.rdy1
    val r2  = e.rdy2
    val atHead = !e.serialize || e.robTag === io.robHeadTag
    valids(i) && r1 && r2 && atHead // `issueBlock` is applied to what is chosen (D-143)
  })

  // Select: one picker per class. The classes are disjoint, so the pickers do not interact.
  val pickedMask = Wire(Vec(c.issueWidth, UInt(c.iqEntries.W)))
  val issueIdx   = Wire(Vec(c.issueWidth, UInt(idxBits.W)))
  def pick(firstLane: Int, grants: Int, inClass: IqEntry => Bool): Unit = {
    var taken = 0.U(c.iqEntries.W)
    for (g <- 0 until grants) {
      val lane = firstLane + g
      val own  =
        if(c.selectPolicy == "oldestFirst") (0 until c.iqEntries).map(i => i -> (readyVec(i) && inClass(entries(i)) && !taken(i)))
        else (g until c.iqEntries by grants).map(i => i -> (readyVec(i) && inClass(entries(i))))
      val req = VecInit(own.map(_._2)).asUInt
      val oh   =
        if (!useAge) PriorityEncoderOH(req)
        else VecInit((0 until own.length).map{k =>
          val blocked = (0 until own.length).map{j =>
            own(j)._2 && isolder(own(j)._1, own(k)._1)
          }.reduce(_ || _)
          own(k)._2 && !blocked
          }).asUInt
      pickedMask(lane)     := Mux(io.issueBlock, 0.U, {
        if(c.selectPolicy == "oldestFirst") oh
        else VecInit((0 until c.iqEntries).map(i => if (i % grants == g) oh(i / grants) else false.B)).asUInt
      })
      io.issue(lane).valid := req.orR && !io.issueBlock
      issueIdx(lane)       := Mux1H(oh, own.map(_._1.U(idxBits.W)))
      taken = taken | pickedMask(lane)
    }
  }
  pick(0, c.intIssueWidth, _.onIntLane)
  // Divides additionally wait until the divider is idle (D-059).
  pick(c.complexLane, c.complexIssueWidth, u => u.isComplex && (io.divReady || !u.isDivOp))
  pick(c.loadLane, c.loadIssueWidth, _.onLoadLane)
  pick(c.storeLane, c.storeIssueWidth, _.isStore)
  val wakeOf = VecInit(entries.map { e =>
    val w = Wire(new IqWake)
    w.hasRd     := e.hasRd
    w.prd       := e.prd
    w.robTag    := e.robTag
    w.serialize := e.serialize
    w.mdpWait   := e.mdpWait
    w.isDivOp   := e.isDivOp
    w
  })
  for (l <- 0 until c.issueWidth) {
    io.wake(l) := Mux1H(pickedMask(l), wakeOf)
    val wakeR = RegNext(io.wake(l))
    when(RegNext(io.issue(l).valid, false.B)) { // `bits` is read from the uop RAM in IS, one cycle after select (D-151)
      assert(wakeR.asUInt === {
        val u = io.issue(l).bits
        val w = Wire(new IqWake)
        w.hasRd := u.hasRd; w.prd := u.prd; w.robTag := u.robTag; w.serialize := u.serialize
        w.mdpWait := u.mdpWait; w.isDivOp := u.isDivOp
        w.asUInt
      }, "IQ wakeup fields differ from the uop")
    }
  }
  val issuedAny = pickedMask.reduce(_ | _)
  private def left(inClass: IqEntry => Bool): Bool =
    VecInit((0 until c.iqEntries).map(i => readyVec(i) && !issuedAny(i) && inClass(entries(i)))).asUInt.orR && !io.issueBlock
  io.intLeft  := left(_.onIntLane)
  io.loadLeft := left(_.onLoadLane)

  // Allocation: the next entries of the free list, in order.
  val enqSlot     = Wire(Vec(c.renameWidth, UInt(idxBits.W)))
  val enqSlotMask = Wire(Vec(c.renameWidth, UInt(c.iqEntries.W)))
  var popCount    = 0.U(log2Ceil(c.renameWidth + 1).W)
  for (k <- 0 until c.renameWidth) {
    val doEnq = io.enq(k).valid && io.enqReady
    enqSlot(k)     := freeList(freeHead + popCount)
    enqSlotMask(k) := Mux(doEnq, UIntToOH(enqSlot(k), c.iqEntries), 0.U(c.iqEntries.W))
    popCount        = popCount + doEnq
    assert(!(io.enq(k).valid && io.flushTag.valid) || AgeTag.isOlder(io.flushTag.bits, io.enq(k).bits.robTag, c.robTagBits),
      "a flush that does not kill a uop entering the IQ")
  }

  private val uopBits = (new MicroOp).getWidth
  private val uopWr   = (0 until c.renameWidth).map { k =>
    val w = Wire(Valid(new LutRamWrite(c.iqEntries, uopBits)))
    w.valid     := enqSlotMask(k).orR
    w.bits.addr := enqSlot(k)
    w.bits.data := io.enq(k).bits.asUInt
    w
  }
  // Read in IS from the registered choice: the picked slot stays in `released` during IS, so `uopWr` cannot touch it (D-151).
  val issueIdxR = RegNext(issueIdx)
  MultiWriteRam(c.iqEntries, uopBits, issueIdxR, uopWr, clock).zip(io.issue).foreach { case (d, i) => i.bits := d.asTypeOf(new MicroOp) }
  private val enqEntry = io.enq.map { q =>
    val u = q.bits
    val e = Wire(new IqEntry)
    e.robTag     := u.robTag
    e.prs1       := u.prs1
    e.prs2       := u.prs2
    e.waitRs1    := u.hasRs1 && u.prs1 =/= 0.U
    e.waitRs2    := u.hasRs2 && u.prs2 =/= 0.U
    e.serialize  := u.serialize
    e.onIntLane  := u.onIntLane
    e.isComplex  := u.isComplex
    e.isDivOp    := u.isDivOp
    e.onLoadLane := u.onLoadLane
    e.isStore    := u.isStore
    e.hasRd      := u.hasRd
    e.prd        := u.prd
    e.mdpWait    := u.mdpWait
    var allocClearHit1 = false.B
    var allocClearHit2 = false.B
    var readySetHit1 = false.B
    var readySetHit2 = false.B
    for (i <- 0 until c.renameWidth) {
      allocClearHit1 = allocClearHit1 || (io.allocClear(i).valid && io.allocClear(i).bits === e.prs1)
      allocClearHit2 = allocClearHit2 || (io.allocClear(i).valid && io.allocClear(i).bits === e.prs2)
    }
    for (j <- 0 until readySetPorts) {
      readySetHit1 = readySetHit1 || (io.readySet(j).valid && io.readySet(j).bits === e.prs1)
      readySetHit2 = readySetHit2 || (io.readySet(j).valid && io.readySet(j).bits === e.prs2)
    }
    e.rdy1      := !e.waitRs1 || (io.readyMask(e.prs1) && !allocClearHit1) || readySetHit1
    e.rdy2      := !e.waitRs2 || (io.readyMask(e.prs2) && !allocClearHit2) || readySetHit2
    e
  }
  if (useAge) {
    for (k <- 0 until c.renameWidth) {
      for (row <- 0 until c.iqEntries) {
        for (col <- 0 until row) {
          when (enqSlotMask(k)(col)) {
            ageMatrix(row)(col).get := valids(row)
          }.elsewhen (enqSlotMask(k)(row)) {
            ageMatrix(row)(col).get := false.B
          }
        }
      }
    }
    for (j2 <- 0 until c.renameWidth) {
      for (j1 <- 0 until j2) {
        for (row <- 0 until c.iqEntries) {
          for (col <- 0 until row) {
            when (enqSlotMask(j1)(row) && enqSlotMask(j2)(col)){
              ageMatrix(row)(col).get := true.B
            }.elsewhen (enqSlotMask(j1)(col) && enqSlotMask(j2)(row)) {
              ageMatrix(row)(col).get := false.B
            }
          }
        }
      }
    }
    for (i <- 0 until c.iqEntries; j <- 0 until c.iqEntries if i != j) {
      when(valids(i) && valids(j)) {
        assert(isolder(i, j) === AgeTag.isOlder(entries(i).robTag, entries(j).robTag, c.robTagBits),
          "IQ age matrix disagrees with the ROB tags")
      }
    }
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
  val taken = Mux(io.flushTag.valid, 0.U, popCount)
  freeHead  := freeHead + taken
  freeTail  := freeTail + pushCount
  freeCount := freeCount + pushCount - taken
  assert(freeCount +& pushCount <= c.iqEntries.U, "IQ entry released twice")

  retMask := (retMask & ~retNow.reduce(_ | _)) | younger
  when(io.flushTag.valid) {
    retLeft := (retCycles + 1).U // an older flush during a return starts over with what is left
  }.elsewhen(retLeft =/= 0.U) {
    retLeft := retLeft - 1.U
  }

  // Update entries
  for (i <- 0 until c.iqEntries) {
    val isIssued = issuedAny(i)

    // Check if any enq lane targets slot i

    val enqHits = VecInit((0 until c.renameWidth).map(k => enqSlotMask(k)(i)))
    val enqHit  = enqHits.asUInt.orR

    when(enqHit) {
      entries(i) := Mux1H(enqHits, enqEntry)
    }
    when(younger(i) || isIssued) {
      valids(i) := false.B
    }.elsewhen(enqHit && !io.flushTag.valid) {
      valids(i) := true.B
    }

    when(valids(i) && !enqHit) {
      for (k <- 0 until readySetPorts) {
        when (io.readySet(k).valid && io.readySet(k).bits === entries(i).prs1) {
          entries(i).rdy1 := true.B
        }
        when (io.readySet(k).valid && io.readySet(k).bits === entries(i).prs2) {
          entries(i).rdy2 := true.B
        }
      }
    }
  }
}
