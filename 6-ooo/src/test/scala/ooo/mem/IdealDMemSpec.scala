// SPDX-License-Identifier: MIT
package ooo.mem

import chisel3._
import chisel3.simulator.scalatest.ChiselSim
import org.scalatest.flatspec.AnyFlatSpec

class IdealDMemSpec extends AnyFlatSpec with ChiselSim {
  "IdealDMem" should "return combinational reads when readLatencyCycles=0" in {
    val init = Seq.fill(16)(0) ++ Seq(0x11, 0x22, 0x33, 0x44)
    simulate(new IdealDMem(sizeBytes = 256, baseAddr = 0x1000, initBytes = init, readLatencyCycles = 0)) { dut =>
      dut.init.valid.poke(false.B)
      dut.io.write.en.poke(false.B)
      dut.io.read.reqValid.poke(false.B)
      dut.io.read.addr.poke(0x1010.U)
      dut.io.read.respValid.expect(true.B)
      dut.io.read.data.expect(0x44332211L.U)
    }
  }

  it should "delay reads by N cycles when readLatencyCycles=N" in {
    val init = Seq.fill(16)(0) ++ Seq(0xaa, 0xbb, 0xcc, 0xdd)
    simulate(new IdealDMem(sizeBytes = 256, baseAddr = 0x1000, initBytes = init, readLatencyCycles = 3)) { dut =>
      dut.init.valid.poke(false.B)
      dut.io.write.en.poke(false.B)
      dut.io.read.reqValid.poke(false.B)
      dut.io.read.addr.poke(0x1010.U)
      dut.io.read.respValid.expect(false.B)

      dut.io.read.reqValid.poke(true.B)
      dut.clock.step() // cycle 0 of latency
      dut.io.read.reqValid.poke(false.B)
      dut.io.read.respValid.expect(false.B)
      dut.clock.step() // 1
      dut.io.read.respValid.expect(false.B)
      dut.clock.step() // 2 → resp
      dut.io.read.respValid.expect(true.B)
      dut.io.read.data.expect(0xddccbbaaL.U)
      dut.clock.step()
      dut.io.read.respValid.expect(false.B)
    }
  }
}
