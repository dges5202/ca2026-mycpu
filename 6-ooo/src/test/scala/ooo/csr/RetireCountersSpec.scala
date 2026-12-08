// SPDX-License-Identifier: MIT
package ooo.csr

import chisel3._
import chisel3.simulator.scalatest.ChiselSim
import ooo.config.CoreConfig
import org.scalatest.flatspec.AnyFlatSpec

class RetireCountersSpec extends AnyFlatSpec with ChiselSim {
  implicit val c: CoreConfig = CoreConfig.RsdMatched

  behavior of "RetireCounters"

  it should "count mcycle and minstret; skip minstret on trap" in {
    simulate(new RetireCounters) { dut =>
      dut.io.retireCount.poke(0.U)
      dut.io.trapTaken.poke(false.B)
      dut.io.inhibitCycle.poke(false.B)
      dut.io.inhibitInstret.poke(false.B)

      dut.clock.step(3)
      dut.io.mcycle.expect(3.U)

      dut.io.retireCount.poke(2.U)
      dut.clock.step(1)
      dut.io.minstret.expect(2.U)
      dut.io.mcycle.expect(4.U)

      dut.io.trapTaken.poke(true.B)
      dut.io.retireCount.poke(1.U)
      dut.clock.step(1)
      dut.io.minstret.expect(2.U) // unchanged
      dut.io.mcycle.expect(5.U)
    }
  }
}
