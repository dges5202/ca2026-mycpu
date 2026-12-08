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
}
