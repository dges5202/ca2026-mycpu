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
    simulate(new IssueQueue(issuePorts = 2)) { dut =>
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
      // Cycle after enq: only lane 1 (0x1004) should issue
      dut.io.issue(0).valid.expect(true.B)
      dut.io.issue(0).bits.pc.expect(0x1004.U)
      dut.io.issue(1).valid.expect(false.B)
      dut.clock.step()

      // Still waiting on p32
      dut.io.issue(0).valid.expect(false.B)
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
    simulate(new IssueQueue(issuePorts = 2)) { dut =>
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
}
