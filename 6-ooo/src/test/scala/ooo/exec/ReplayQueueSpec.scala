// SPDX-License-Identifier: MIT
package ooo.exec

import chisel3._
import chisel3.simulator.scalatest.ChiselSim
import ooo.common.MicroOp
import ooo.config.CoreConfig
import org.scalatest.flatspec.AnyFlatSpec

class ReplayQueueSpec extends AnyFlatSpec with ChiselSim {
  implicit val c: CoreConfig = ooo.TestConfig.base.copy(replayEntries = 8)

  private def idle(dut: ReplayQueue): Unit = {
    dut.io.flush.valid.poke(false.B)
    dut.io.flush.bits.poke(0.U)
    dut.io.pendingNext.poke(0.U)
    dut.io.pendSet.valid.poke(false.B)
    dut.io.pendSet.bits.poke(0.U)
    dut.io.pendClr.valid.poke(false.B)
    dut.io.pendClr.bits.poke(0.U)
    for (p <- 0 until 2) {
      dut.io.push(p).valid.poke(false.B)
      dut.io.push(p).bits.poke(0.U.asTypeOf(new MicroOp))
    }
  }

  private def push(dut: ReplayQueue, p: Int, tag: Int, prs1: Int = 0, div: Boolean = false): Unit = {
    dut.io.push(p).valid.poke(true.B)
    dut.io.push(p).bits.poke(0.U.asTypeOf(new MicroOp))
    dut.io.push(p).bits.robTag.poke(tag.U)
    dut.io.push(p).bits.hasRs1.poke((prs1 != 0).B)
    dut.io.push(p).bits.prs1.poke(prs1.U)
    dut.io.push(p).bits.isDivOp.poke(div.B)
  }

  private def expectPop(dut: ReplayQueue, tags: Option[Int]*): Unit = {
    dut.io.popFire.expect(tags.exists(_.isDefined).B)
    for ((t, p) <- tags.zipWithIndex) {
      dut.io.pop(p).valid.expect(t.isDefined.B)
      t.foreach(x => dut.io.pop(p).bits.robTag.expect(x.U))
    }
  }

  "ReplayQueue" should "hold the head for a pending load and then replay groups in order with their spacing" in {
    simulate(new ReplayQueue(lanes = 2)) { dut =>
      idle(dut)
      dut.clock.step()
      val pend = BigInt(1) << 40
      // Group A (tags 3, 4) reads p40; group B (tag 5) comes 3 cycles after it.
      push(dut, 0, 3, prs1 = 40)
      push(dut, 1, 4)
      dut.io.pendingNext.poke(pend.U)
      dut.clock.step()
      idle(dut)
      dut.io.pendingNext.poke(pend.U)
      expectPop(dut, None, None)
      dut.clock.step(2)
      push(dut, 1, 5)
      dut.clock.step()
      idle(dut)
      dut.io.pendingNext.poke(pend.U)
      // The mask is given a cycle ahead: it is clear from the fourth of these cycles on.
      for (i <- 0 until 4) {
        if (i == 3) dut.io.pendingNext.poke(0.U)
        expectPop(dut, None, None) // B has no pending source but stays behind A
        dut.clock.step()
      }
      expectPop(dut, Some(3), Some(4))
      dut.clock.step()
      expectPop(dut, None, None)
      dut.clock.step()
      expectPop(dut, None, None)
      dut.clock.step()
      expectPop(dut, None, Some(5))
      dut.clock.step()
      expectPop(dut, None, None)
      dut.io.count.expect(0.U)
    }
  }

  it should "drop flushed uops in place and remove an empty group without issuing" in {
    simulate(new ReplayQueue(lanes = 2)) { dut =>
      idle(dut)
      dut.clock.step()
      val pend = BigInt(1) << 40
      push(dut, 0, 2, prs1 = 40)
      push(dut, 1, 6)
      dut.io.pendingNext.poke(pend.U)
      dut.clock.step()
      push(dut, 0, 7, div = true)
      dut.io.push(1).valid.poke(false.B)
      dut.clock.step()
      idle(dut) // the load returns: the mask is clear in the next cycle
      dut.io.hasDiv.expect(true.B)
      dut.io.flush.valid.poke(true.B)
      dut.io.flush.bits.poke(3.U)
      dut.clock.step()
      idle(dut)
      dut.io.hasDiv.expect(false.B)
      expectPop(dut, Some(2), None)
      dut.clock.step()
      expectPop(dut, None, None)
      dut.clock.step()
      dut.io.count.expect(0.U)
    }
  }

  it should "raise almostFull while the groups in flight still fit" in {
    simulate(new ReplayQueue(lanes = 2)) { dut =>
      idle(dut)
      dut.clock.step()
      for (i <- 0 until 8) {
        dut.io.almostFull.expect((i >= 8 - 4).B)
        push(dut, 0, i + 1, prs1 = 40)
        dut.io.pendingNext.poke((BigInt(1) << 40).U)
        dut.clock.step()
      }
      dut.io.count.expect(8.U)
      dut.io.almostFull.expect(true.B)
    }
  }
}
