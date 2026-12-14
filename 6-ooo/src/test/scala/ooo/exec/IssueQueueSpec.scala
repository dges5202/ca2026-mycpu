// SPDX-License-Identifier: MIT
package ooo.exec

import chisel3._
import chisel3.simulator.scalatest.ChiselSim
import ooo.common.AgeTag
import ooo.config.CoreConfig
import org.scalatest.flatspec.AnyFlatSpec

class IssueQueueSpec extends AnyFlatSpec with ChiselSim {
  implicit val c: CoreConfig = CoreConfig.RsdMatched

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
      dut.io.issue(1).bits.pc.expect(0x1004.U)
      dut.io.issue(0).valid.expect(false.B)
      dut.clock.step()

      // Still waiting on p32
      dut.io.issue(0).valid.expect(false.B)
      dut.io.issue(1).valid.expect(false.B)
      dut.io.count.expect(1.U)

      // Wake up p32
      dut.io.readyMask.poke((maskInit | (BigInt(1) << 32)).U)
      dut.io.issue(0).valid.expect(true.B)
      dut.io.issue(0).bits.pc.expect(0x1000.U)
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
      dut.io.count.expect(1.U)

      // Wake p32 -> only 0x2000 issues
      dut.io.readyMask.poke((maskInit | (BigInt(1) << 32)).U)
      dut.io.issue(0).valid.expect(true.B)
      dut.io.issue(0).bits.pc.expect(0x2000.U)
      dut.io.issue(1).valid.expect(false.B)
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
      want.get(l).foreach(t => dut.io.issue(l).bits.robTag.expect(t.U, s"lane $l"))
    }
  }

  it should "issue every class on its own lane in one cycle (D-079 slice 00c)" in {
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
      dut.clock.step()
      dut.io.count.expect(0.U)
    }
  }

  // RSD `Primitives/Picker.sv`, module InterleavedPicker, written as a plain loop.
  private def interleavedPick(req: Seq[Boolean], grants: Int): Seq[Option[Int]] =
    (0 until grants).map(p => (p until req.size by grants).find(req(_)))

  it should "select as RSD's pickers on random contents (D-023)" in {
    val rnd = new scala.util.Random(5)
    simulate(new IssueQueue) { dut =>
      zeroEnq(dut)
      val slots    = Array.fill[Option[(Int, Int, Int)]](c.iqEntries)(None) // (tag, class, source register)
      var tag      = 0
      var conflict = 0 // cycles in which two int uops were ready, but only in one half of the queue
      for (_ <- 0 until 1500) {
        zeroEnq(dut)
        val mask = BigInt(64, rnd) | 1
        dut.io.readyMask.poke(mask.U)
        val ready = slots.map(_.exists(e => mask.testBit(e._3)))
        def req(cls: Int) = slots.indices.map(i => ready(i) && slots(i).get._2 == cls)
        val want = interleavedPick(req(0), c.intIssueWidth) ++ (1 to 3).flatMap(k => interleavedPick(req(k), 1))
        if (req(0).count(identity) >= 2 && want.take(c.intIssueWidth).exists(_.isEmpty)) conflict += 1

        // New uops take the lowest free entries (our allocation, not RSD's free list).
        val free = slots.indices.filter(slots(_).isEmpty)
        val room = free.size >= c.renameWidth
        dut.io.enqReady.expect(room.B)
        val news = if (!room) Nil else Seq.fill(rnd.nextInt(c.renameWidth + 1)) {
          tag = (tag + 1) % c.robEntries
          (tag, Seq(0, 0, 0, 1, 2, 3)(rnd.nextInt(6)), 1 + rnd.nextInt(c.physRegs - 1))
        }
        for (((t, cls, prs), k) <- news.zipWithIndex) {
          put(dut, k, t, if (cls == 2) LoadInst else if (cls == 3) StoreInst else AddInst, complex = cls == 1)
          dut.io.enq(k).bits.prs1.poke(prs.U)
        }
        expectLanes(dut, want.zipWithIndex.collect { case (Some(i), lane) => lane -> slots(i).get._1 }: _*)
        dut.clock.step()
        want.flatten.foreach(i => slots(i) = None)
        news.zip(free).foreach { case (e, i) => slots(i) = Some(e) }
      }
      assert(conflict > 0, "never saw two ready int uops in the same half")
    }
  }
}
