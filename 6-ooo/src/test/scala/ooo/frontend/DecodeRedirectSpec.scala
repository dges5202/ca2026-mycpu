// SPDX-License-Identifier: MIT
package ooo.frontend

import chisel3._
import chisel3.simulator.scalatest.ChiselSim
import ooo.common.MicroOp
import ooo.config.CoreConfig
import org.scalatest.flatspec.AnyFlatSpec

class DecodeRedirectSpec extends AnyFlatSpec with ChiselSim {
  implicit val c: CoreConfig = CoreConfig.RsdMatched

  behavior of "DecodeRedirect"

  it should "redirect jal when fetch target mismatches" in {
    simulate(new DecodeRedirect) { dut =>
      for (i <- 0 until c.renameWidth) {
        dut.io.in(i).poke(0.U.asTypeOf(new MicroOp))
      }
      dut.io.fire.poke(true.B)
      dut.io.rasPeek.poke(0.U)

      dut.io.in(0).valid.poke(true.B)
      dut.io.in(0).isJal.poke(true.B)
      dut.io.in(0).jalTarget.poke(0x1200.U)
      dut.io.in(0).predTaken.poke(true.B)
      dut.io.in(0).predTarget.poke(0x1100.U) // wrong
      dut.io.in(0).predValid.poke(true.B)

      dut.io.in(1).valid.poke(true.B)
      dut.io.redirect.valid.expect(true.B)
      dut.io.redirect.target.expect(0x1200.U)
      dut.io.out(0).predTaken.expect(true.B)
      dut.io.out(0).predTarget.expect(0x1200.U) // execute must not recover again
      dut.io.kill(1).expect(true.B)
    }
  }

  it should "redirect return to RAS peek" in {
    simulate(new DecodeRedirect) { dut =>
      for (i <- 0 until c.renameWidth) {
        dut.io.in(i).poke(0.U.asTypeOf(new MicroOp))
      }
      dut.io.fire.poke(true.B)
      dut.io.rasPeek.poke(0x2004.U)

      dut.io.in(0).valid.poke(true.B)
      dut.io.in(0).isJalr.poke(true.B)
      dut.io.in(0).isReturn.poke(true.B)
      dut.io.in(0).predTaken.poke(true.B)
      dut.io.in(0).predTarget.poke(0x3000.U) // BTB stale
      dut.io.in(0).predValid.poke(true.B)

      dut.io.redirect.valid.expect(true.B)
      dut.io.redirect.target.expect(0x2004.U)
    }
  }

  it should "not redirect from slots behind an unpredicted jalr" in {
    simulate(new DecodeRedirect) { dut =>
      for (i <- 0 until c.renameWidth) {
        dut.io.in(i).poke(0.U.asTypeOf(new MicroOp))
      }
      dut.io.fire.poke(true.B)
      dut.io.rasPeek.poke(0.U)

      // slot 0: jalr with no prediction (target known only at execute)
      dut.io.in(0).valid.poke(true.B)
      dut.io.in(0).isJalr.poke(true.B)
      dut.io.in(0).predTaken.poke(false.B)

      // slot 1: a jal that would normally redirect (wrong path: fall-through of the jalr)
      dut.io.in(1).valid.poke(true.B)
      dut.io.in(1).isJal.poke(true.B)
      dut.io.in(1).jalTarget.poke(0x1200.U)
      dut.io.in(1).predTaken.poke(false.B)

      dut.io.redirect.valid.expect(false.B)
      dut.io.kill(1).expect(true.B)
      dut.io.kill(0).expect(false.B)
    }
  }

  it should "redirect a predicted-taken branch whose BTB target is wrong, to its target (RSD, item 0c)" in {
    simulate(new DecodeRedirect) { dut =>
      for (i <- 0 until c.renameWidth) {
        dut.io.in(i).poke(0.U.asTypeOf(new MicroOp))
      }
      dut.io.fire.poke(true.B)
      dut.io.rasPeek.poke(0.U)
      dut.io.in(0).valid.poke(true.B)
      dut.io.in(0).pc.poke(0x1000.U)
      dut.io.in(0).inst.poke("h10000063".U) // beq x0, x0, +0x100
      dut.io.in(0).isBranch.poke(true.B)
      dut.io.in(0).predValid.poke(true.B)
      dut.io.in(0).predTaken.poke(true.B)
      dut.io.in(0).predTarget.poke(0x1800.U) // BTB alias
      dut.io.in(1).valid.poke(true.B)
      dut.io.redirect.valid.expect(true.B)
      dut.io.redirect.target.expect(0x1100.U)
      dut.io.out(0).predTarget.expect(0x1100.U)
      dut.io.kill(1).expect(true.B)
    }
  }
}
