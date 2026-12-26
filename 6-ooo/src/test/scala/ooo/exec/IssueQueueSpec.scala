// SPDX-License-Identifier: MIT
package ooo.exec

import chisel3._
import chisel3.simulator.scalatest.ChiselSim
import ooo.common.AgeTag
import ooo.config.CoreConfig
import org.scalatest.flatspec.AnyFlatSpec

class IssueQueueSpec extends AnyFlatSpec with ChiselSim {
  implicit val c: CoreConfig = ooo.TestConfig.base

  private def zeroEnq(dut: IssueQueue): Unit = {
    for (k <- 0 until c.renameWidth) {
      dut.io.enq(k).valid.poke(false.B)
      dut.io.enq(k).bits.valid.poke(false.B)
      dut.io.enq(k).bits.pc.poke(0.U)
      dut.io.enq(k).bits.inst.poke(0.U)
      dut.io.enq(k).bits.robTag.poke(0.U)
      dut.io.enq(k).bits.hasRs1.poke(false.B)
      dut.io.enq(k).bits.hasRs2.poke(false.B)
      dut.io.enq(k).bits.prs1.poke(0.U)
      dut.io.enq(k).bits.prs2.poke(0.U)
      dut.io.enq(k).bits.hasRd.poke(false.B)
      dut.io.enq(k).bits.prd.poke(0.U)
    }
    dut.io.flushTag.valid.poke(false.B)
    dut.io.flushTag.bits.poke(0.U)
    dut.io.robHeadTag.poke(0.U)
    dut.io.divReady.poke(true.B)
    dut.io.issueBlock.poke(false.B)
    for (s <- dut.io.readySet) { s.valid.poke(false.B); s.bits.poke(0.U) }
    for (a <- dut.io.allocClear) { a.valid.poke(false.B); a.bits.poke(0.U) }
  }

  "IssueQueue" should "issue ready younger op out of order and wake older op later" in {
    simulate(new IssueQueue) { dut =>
      zeroEnq(dut)
      // Only p0..p31 ready; p32 NOT ready
      val maskInit = (BigInt(1) << 32) - 1
      dut.io.readyMask.poke(maskInit.U)
      dut.clock.step()

      // Enqueue two ops:
      // lane 0: pc=0x1000, depends on p32 (not ready)
      dut.io.enq(0).valid.poke(true.B)
      dut.io.enq(0).bits.valid.poke(true.B)
      dut.io.enq(0).bits.pc.poke(0x1000.U)
      dut.io.enq(0).bits.robTag.poke(0.U)
      dut.io.enq(0).bits.hasRs1.poke(true.B)
      dut.io.enq(0).bits.prs1.poke(32.U)

      // lane 1: pc=0x1004, depends on p1 (ready)
      dut.io.enq(1).valid.poke(true.B)
      dut.io.enq(1).bits.valid.poke(true.B)
      dut.io.enq(1).bits.pc.poke(0x1004.U)
      dut.io.enq(1).bits.robTag.poke(1.U)
      dut.io.enq(1).bits.hasRs1.poke(true.B)
      dut.io.enq(1).bits.prs1.poke(1.U)
      dut.clock.step()

      zeroEnq(dut)
      // Cycle after enq: only 0x1004 should issue. It is in entry 1, so it belongs to int lane 1.
      dut.io.issue(1).valid.expect(true.B)
      dut.io.wake(1).robTag.expect(1.U)
      dut.io.issue(0).valid.expect(false.B)
      dut.clock.step()
      dut.io.issue(1).bits.pc.expect(0x1004.U) // uop RAM read arrives in IS, one cycle after select (D-151)

      // Still waiting on p32
      dut.io.issue(0).valid.expect(false.B)
      dut.io.issue(1).valid.expect(false.B)
      dut.io.count.expect(2.U) // an issued entry returns one cycle later

      // The PRF sets p32 ready in this cycle; the entry has it in the next (D-155)
      dut.io.readySet(0).valid.poke(true.B)
      dut.io.readySet(0).bits.poke(32.U)
      dut.io.issue(0).valid.expect(false.B)
      dut.io.count.expect(2.U)
      dut.clock.step()
      zeroEnq(dut)
      dut.io.readyMask.poke((maskInit | (BigInt(1) << 32)).U)
      dut.io.issue(0).valid.expect(true.B)
      dut.io.wake(0).robTag.expect(0.U)
      dut.io.count.expect(1.U)
      dut.clock.step()
      dut.io.issue(0).bits.pc.expect(0x1000.U)
      dut.io.count.expect(1.U)
      dut.clock.step()
      dut.io.count.expect(0.U)
    }
  }

  it should "squash younger entries on flushTag while preserving older entries" in {
    simulate(new IssueQueue) { dut =>
      zeroEnq(dut)
      val maskInit = (BigInt(1) << 32) - 1
      dut.io.readyMask.poke(maskInit.U)
      dut.clock.step()

      // Enqueue two ops both waiting on p32: robTag 2 (older) and robTag 5 (younger)
      dut.io.enq(0).valid.poke(true.B)
      dut.io.enq(0).bits.valid.poke(true.B)
      dut.io.enq(0).bits.pc.poke(0x2000.U)
      dut.io.enq(0).bits.robTag.poke(2.U)
      dut.io.enq(0).bits.hasRs1.poke(true.B)
      dut.io.enq(0).bits.prs1.poke(32.U)

      dut.io.enq(1).valid.poke(true.B)
      dut.io.enq(1).bits.valid.poke(true.B)
      dut.io.enq(1).bits.pc.poke(0x2004.U)
      dut.io.enq(1).bits.robTag.poke(5.U)
      dut.io.enq(1).bits.hasRs1.poke(true.B)
      dut.io.enq(1).bits.prs1.poke(32.U)
      dut.clock.step()

      zeroEnq(dut)
      dut.io.count.expect(2.U)

      // Flush younger than robTag 3 -> robTag 5 squashed, robTag 2 kept
      dut.io.flushTag.valid.poke(true.B)
      dut.io.flushTag.bits.poke(3.U)
      dut.clock.step()

      dut.io.flushTag.valid.poke(false.B)
      // Return of flushed entries: 8 cycles of two entries each in RsdMatched, and one more until rename may go on.
      dut.io.count.expect(2.U)
      dut.clock.step()
      dut.io.count.expect(1.U)
      for (_ <- 1 until c.iqEntries / c.iqReturnWidth + 1) { dut.io.renameHold.expect(c.iqRenameHold.B); dut.clock.step() }
      dut.io.renameHold.expect(false.B)

      // Wake p32 -> only 0x2000 issues
      // The PRF sets p32 ready in this cycle; the entry has it in the next (D-155)
      dut.io.readySet(0).valid.poke(true.B)
      dut.io.readySet(0).bits.poke(32.U)
      dut.io.issue(0).valid.expect(false.B)
      dut.clock.step()
      zeroEnq(dut)
      dut.io.readyMask.poke((maskInit | (BigInt(1) << 32)).U)
      dut.io.issue(0).valid.expect(true.B)
      dut.io.wake(0).robTag.expect(2.U)
      dut.io.issue(1).valid.expect(false.B)
      dut.clock.step()
      dut.io.issue(0).bits.pc.expect(0x2000.U)
    }
  }

  private val AddInst   = BigInt(0x33)
  private val LoadInst  = BigInt(0x2003)
  private val StoreInst = BigInt(0x2023)

  private def put(dut: IssueQueue, k: Int, tag: Int, inst: BigInt, complex: Boolean = false, div: Boolean = false,
      serialize: Boolean = false): Unit = {
    dut.io.enq(k).valid.poke(true.B)
    dut.io.enq(k).bits.inst.poke(inst.U)
    dut.io.enq(k).bits.robTag.poke(tag.U)
    dut.io.enq(k).bits.isComplex.poke(complex.B)
    dut.io.enq(k).bits.isDivOp.poke(div.B)
    dut.io.enq(k).bits.serialize.poke(serialize.B)
    dut.io.enq(k).bits.hasRs1.poke(true.B)
    dut.io.enq(k).bits.prs1.poke(32.U) // all wait for p32
  }

  private def expectLanes(dut: IssueQueue, tags: (Int, Int)*): Unit = {
    val want = tags.toMap
    for (l <- 0 until c.issueWidth) {
      dut.io.issue(l).valid.expect(want.contains(l).B, s"lane $l")
      want.get(l).foreach(t => dut.io.wake(l).robTag.expect(t.U, s"lane $l"))
    }
  }

  it should "issue every class on its own lane in one cycle (D-079 slice 00c)" in {
    assume(c.intIssueWidth == 2, "entries and lanes below are for 2 int lanes; the random test covers the others")
    simulate(new IssueQueue) { dut =>
      zeroEnq(dut)
      dut.io.enq.foreach { e => e.bits.serialize.poke(false.B); e.bits.isComplex.poke(false.B); e.bits.isDivOp.poke(false.B) }
      val ready0 = (BigInt(1) << 32) - 1
      dut.io.readyMask.poke(ready0.U)
      dut.clock.step()
      put(dut, 0, 1, LoadInst); put(dut, 1, 2, AddInst); dut.clock.step()
      put(dut, 0, 3, AddInst, complex = true, div = true); put(dut, 1, 4, StoreInst); dut.clock.step()
      put(dut, 0, 5, AddInst); put(dut, 1, 6, AddInst); dut.clock.step()
      put(dut, 0, 7, AddInst, complex = true); put(dut, 1, 8, BigInt(0x73), serialize = true); dut.clock.step()
      zeroEnq(dut)
      expectLanes(dut)
      // The PRF sets p32 ready in this cycle; the entry has it in the next (D-155)
      dut.io.readySet(0).valid.poke(true.B)
      dut.io.readySet(0).bits.poke(32.U)
      dut.clock.step()
      zeroEnq(dut)
      dut.io.readyMask.poke((ready0 | (BigInt(1) << 32)).U)
      dut.io.robHeadTag.poke(1.U)
      dut.io.divReady.poke(false.B)
      // Two int (entry 4 on lane 0, entry 1 on lane 1), the mul (the divide waits for the divider), the
      // load, the store.
      expectLanes(dut, 0 -> 5, 1 -> 2, c.complexLane -> 7, c.loadLane -> 1, c.storeLane -> 4)
      dut.clock.step()
      expectLanes(dut, 1 -> 6) // entry 5; the serialize op is not at the ROB head yet
      dut.clock.step()
      dut.io.robHeadTag.poke(8.U)
      dut.io.divReady.poke(true.B)
      expectLanes(dut, c.complexLane -> 3, c.loadLane -> 8) // serialize ops use the load lane
      dut.clock.step(2)
      dut.io.count.expect(0.U)
    }
  }

  // RSD `Primitives/Picker.sv`, module InterleavedPicker, written as a plain loop; the two oldest-first policies
  // (D-140) choose by age, `older(i)` being how many uops entered after entry i.
  private def modelPick(policy: String, req: Seq[Boolean], grants: Int, older: Int => Int): Seq[Option[Int]] = {
    def group(p: Int) = (p until req.size by grants).filter(req(_))
    policy match {
      case "rsdInterleaved"    => (0 until grants).map(p => group(p).headOption)
      case "oldestInterleaved" => (0 until grants).map(p => group(p).maxByOption(older))
      case "oldestFirst"       => req.indices.filter(req(_)).sortBy(i => -older(i)).map(Some(_)).padTo(grants, None).take(grants)
    }
  }

  for (policy <- Seq("rsdInterleaved", "oldestInterleaved", "oldestFirst"); hold <- Seq(true, false))
    it should s"select ($policy) and allocate on random contents and flushes, rename ${if (hold) "waits for" else "does not wait for"} the return (D-023, D-088, D-140, D-147)" in randomRun(policy, hold)

  private def randomRun(policy: String, renameHold: Boolean): Unit = {
    val rnd = new scala.util.Random(5)
    val setPorts = 4
    simulate(new IssueQueue(setPorts)(c.copy(selectPolicy = policy, iqRenameHold = renameHold))) { dut =>
      zeroEnq(dut)
      val tags     = 1 << c.robTagBits
      val slots    = Array.fill[Option[(Int, Int, Int)]](c.iqEntries)(None) // (tag, class, source register)
      val free     = scala.collection.mutable.Queue.from(0 until c.iqEntries)
      var issued   = Seq.empty[Int] // issued in the last cycle
      val flushed  = scala.collection.mutable.Set.empty[Int] // not yet back in the free list
      var retCycle = -1 // cycle of the return of flushed entries, -1: none
      var tag      = 0
      var conflict, reflush, enqOnFlush = 0
      // The PRF's ready bits (D-155): the entries see `readySet` and `allocClear` one cycle before `readyMask` has them.
      // `allocClear` never names a source of an entry, as in the core, where a register is free only when no uop reads it.
      var regReady = (BigInt(c.physRegs, rnd) & BigInt(c.physRegs, rnd)) | 1
      def age(t: Int) = (tag - t + tags) % tags
      for (_ <- 0 until 4000) {
        zeroEnq(dut)
        val old  = slots.flatten.exists(e => age(e._1) > c.robEntries - 8) // keep all tags within one ROB
        val mask = regReady
        dut.io.readyMask.poke(mask.U)
        val ready = slots.map(_.exists(e => mask.testBit(e._3)))
        def req(cls: Int) = slots.indices.map(i => ready(i) && slots(i).get._2 == cls)
        def pick(r: Seq[Boolean], grants: Int) = modelPick(policy, r, grants, i => age(slots(i).get._1))
        val block = rnd.nextInt(6) == 0 // the replay queue issues, or is almost full: nothing is chosen
        dut.io.issueBlock.poke(block.B)
        val want = if (block) Seq.fill(c.issueWidth)(None) else pick(req(0), c.intIssueWidth) ++ (1 to 3).flatMap(k => pick(req(k), 1))
        if (!block && req(0).count(identity) >= 2 && want.take(c.intIssueWidth).exists(_.isEmpty)) conflict += 1

        val live  = slots.flatten.map(_._1).toSeq
        val flush = if (live.nonEmpty && rnd.nextInt(25) == 0) Some(live(rnd.nextInt(live.size))) else None
        flush.foreach { t => dut.io.flushTag.valid.poke(true.B); dut.io.flushTag.bits.poke(t.U) }
        val kill = slots.indices.filter(i => flush.exists(t => slots(i).exists(e => age(e._1) < age(t))))
        if (flush.isDefined && retCycle >= 0) reflush += 1

        val hold = renameHold && retCycle >= 0
        val room = free.size >= c.renameWidth && !hold // a group that comes with a flush is dropped (D-148)
        dut.io.enqReady.expect(room.B)
        dut.io.renameHold.expect(hold.B)
        dut.io.count.expect((c.iqEntries - free.size).U)
        val news = if (!room || old) Nil else Seq.fill(rnd.nextInt(c.renameWidth + 1)) {
          tag = (tag + 1) % tags
          (tag, Seq(0, 0, 0, 1, 2, 3)(rnd.nextInt(6)), 1 + rnd.nextInt(c.physRegs - 1))
        }
        for (((t, cls, prs), k) <- news.zipWithIndex) {
          put(dut, k, t, if (cls == 2) LoadInst else if (cls == 3) StoreInst else AddInst, complex = cls == 1)
          dut.io.enq(k).bits.prs1.poke(prs.U)
        }
        // When the tags get old, nothing enters and what the entries wait for is woken, so that they drain.
        val waiting = slots.flatten.map(_._3).filterNot(mask.testBit).distinct
        val sets = (0 until setPorts).flatMap { k =>
          if (old && k < waiting.size) Some(waiting(k))
          else if (rnd.nextInt(3) == 0) Some(1 + rnd.nextInt(c.physRegs - 1)) else None
        }
        for ((r, k) <- sets.zipWithIndex) { dut.io.readySet(k).valid.poke(true.B); dut.io.readySet(k).bits.poke(r.U) }
        val sources = (slots.flatten.map(_._3) ++ news.map(_._3)).toSet
        val clears = (0 until c.renameWidth).flatMap { _ =>
          val r = 1 + rnd.nextInt(c.physRegs - 1)
          if (rnd.nextInt(2) == 0 && !sources(r)) Some(r) else None
        }
        // A source of a new uop that a uop of the same group writes: cleared and set in the same cycle, or only cleared.
        val sameGroup = (if (news.nonEmpty && rnd.nextInt(4) == 0) Some(news(rnd.nextInt(news.size))._3) else None)
          .filterNot(r => slots.flatten.exists(_._3 == r))
        val allClears = clears ++ sameGroup
        for ((r, k) <- allClears.take(c.renameWidth).zipWithIndex) {
          dut.io.allocClear(k).valid.poke(true.B); dut.io.allocClear(k).bits.poke(r.U)
        }
        for (r <- allClears.take(c.renameWidth)) regReady = regReady.clearBit(r)
        for (r <- sets) regReady = regReady.setBit(r)
        regReady = regReady | 1
        val laneTags = want.zipWithIndex.collect { case (Some(i), lane) => lane -> slots(i).get._1 }
        expectLanes(dut, laneTags: _*)
        dut.clock.step()
        laneTags.foreach { case (lane, t) => dut.io.issue(lane).bits.robTag.expect(t.U, s"lane $lane IS uop") }

        if (flush.isEmpty) news.foreach(e => slots(free.dequeue()) = Some(e)) else if (news.nonEmpty) enqOnFlush += 1
        free ++= issued
        if (retCycle >= 0) for (i <- c.iqReturnWidth * retCycle until c.iqReturnWidth * (retCycle + 1) if flushed.remove(i)) free += i
        issued = want.flatten.filterNot(kill.contains)
        (want.flatten ++ kill).foreach(i => slots(i) = None)
        flushed ++= kill
        retCycle = if (flush.isDefined) 0 else if (retCycle < 0 || retCycle == c.iqEntries / c.iqReturnWidth) -1 else retCycle + 1
      }
      assert(policy == "oldestFirst" || conflict > 0, "never saw two ready int uops in the same half")
      assert(reflush > 0, "never saw a flush during the return of flushed entries")
      assert(enqOnFlush > 0, "never saw a group enter with a flush")
    }
  }
}
