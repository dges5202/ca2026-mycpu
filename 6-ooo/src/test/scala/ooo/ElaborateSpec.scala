// SPDX-License-Identifier: MIT
package ooo

import chisel3._
import chisel3.simulator.scalatest.ChiselSim
import ooo.config.CoreConfig
import org.scalatest.flatspec.AnyFlatSpec

class ElaborateSpec extends AnyFlatSpec with ChiselSim {
  behavior of "M1 Core skeleton"

  it should "elaborate RsdMatched" in {
    simulate(new CoreTop(CoreConfig.RsdMatched)) { dut =>
      dut.clock.step(1)
      // commitOk may be false; we only require the model to run
      val _ = dut.io.commitOk.peek().litToBoolean
    }
  }

  it should "elaborate BestIpc named config" in {
    simulate(new CoreTop(CoreConfig.BestIpc)) { dut =>
      dut.clock.step(1)
    }
  }

  it should "derive RsdMatched tag widths" in {
    val c = CoreConfig.RsdMatched
    assert(c.robEntries == 64)
    assert(c.iqEntries == 16)
    assert(c.physRegs == 64)
    assert(c.robTagBits == 7) // log2(64)+1 wrap
    assert(c.phtEntries == 2048)
    assert(c.rasRestore)
  }
}
