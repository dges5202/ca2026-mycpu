// SPDX-License-Identifier: MIT
package ooo

import chisel3._
import chisel3.simulator.scalatest.ChiselSim
import ooo.config.CoreConfig
import org.scalatest.flatspec.AnyFlatSpec

class ElaborateSpec extends AnyFlatSpec with ChiselSim {
  behavior of "M1/M2 Core skeleton"

  it should "elaborate RsdMatched" in {
    simulate(new CoreTop(CoreConfig.RsdMatched)) { dut =>
      dut.io.active.poke(false.B)
      dut.clock.step(1)
      val _ = dut.io.commitOk.peek().litToBoolean
    }
  }

  it should "elaborate BestIpc named config" in {
    simulate(new CoreTop(CoreConfig.BestIpc)) { dut =>
      dut.io.active.poke(false.B)
      dut.clock.step(1)
    }
  }

  it should "derive RsdMatched tag widths" in {
    val c = CoreConfig.RsdMatched
    assert(c.robEntries == 64)
    assert(c.iqEntries == 16)
    assert(c.physRegs == 64)
    assert(c.robTagBits == 7)
    assert(c.phtEntries == 2048)
    assert(c.rasRestore)
  }
}
