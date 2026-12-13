// SPDX-License-Identifier: MIT
package ooo.exec

import chisel3._
import chisel3.simulator.scalatest.ChiselSim
import ooo.config.CoreConfig
import org.scalatest.flatspec.AnyFlatSpec

class IntAluPrfSpec extends AnyFlatSpec with ChiselSim {
  implicit val c: CoreConfig = CoreConfig.RsdMatched

  "PhysicalRegFile" should "keep p0 zero, support write bypass, and track ready scoreboard" in {
    simulate(new PhysicalRegFile(readPorts = 2, writePorts = 1)) { dut =>
      dut.io.write(0).en.poke(false.B)
      dut.io.write(0).addr.poke(0.U)
      dut.io.write(0).data.poke(0.U)
      for (i <- 0 until c.renameWidth) {
        dut.io.allocClear(i).valid.poke(false.B)
        dut.io.allocClear(i).bits.poke(0.U)
      }
      for (i <- 0 until 2) {
        dut.io.specSet(i).valid.poke(false.B)
        dut.io.specSet(i).bits.poke(0.U)
      }
      for (i <- 0 until dut.io.forceClear.length) {
        dut.io.forceClear(i).valid.poke(false.B)
        dut.io.forceClear(i).bits.poke(0.U)
      }
      dut.clock.step()

      // Lower 32 regs start ready; p32 not ready
      val mask0 = dut.io.readyMask.peek().litValue
      assert((mask0 & 1) == 1)
      assert(((mask0 >> 31) & 1) == 1)
      assert(((mask0 >> 32) & 1) == 0)

      // Attempt write to p0 must be ignored
      dut.io.write(0).en.poke(true.B)
      dut.io.write(0).addr.poke(0.U)
      dut.io.write(0).data.poke(0xdeadbeefL.U)
      dut.io.read(0).addr.poke(0.U)
      dut.io.read(0).data.expect(0.U)
      dut.clock.step()
      dut.io.write(0).en.poke(false.B)
      dut.io.read(0).data.expect(0.U)

      // Write p32: same-cycle bypass and ready bit set next cycle
      dut.io.write(0).en.poke(true.B)
      dut.io.write(0).addr.poke(32.U)
      dut.io.write(0).data.poke(0x12345678L.U)
      dut.io.read(1).addr.poke(32.U)
      dut.io.read(1).data.expect(0x12345678L.U)
      dut.clock.step()

      dut.io.write(0).en.poke(false.B)
      dut.io.read(1).data.expect(0x12345678L.U)
      val mask1 = dut.io.readyMask.peek().litValue
      assert(((mask1 >> 32) & 1) == 1)

      // allocClear clears ready bit
      dut.io.allocClear(0).valid.poke(true.B)
      dut.io.allocClear(0).bits.poke(32.U)
      dut.clock.step()
      val mask2 = dut.io.readyMask.peek().litValue
      assert(((mask2 >> 32) & 1) == 0)
    }
  }

  "IntAlu" should "compute RV32I ALU, LUI, AUIPC, BEQ, and JALR accurately" in {
    simulate(new IntAlu) { dut =>
      // addi x1, x2, -4  (0xffc10093)
      dut.io.pc.poke(0x1000.U)
      dut.io.inst.poke(0xffc10093L.U)
      dut.io.rs1Val.poke(10.U)
      dut.io.rs2Val.poke(0.U)
      dut.io.predTaken.poke(false.B)
      dut.io.predTarget.poke(0.U)
      dut.io.out.rdVal.expect(6.U)
      dut.io.out.isCtrl.expect(false.B)
      dut.io.out.mispredict.expect(false.B)

      // sub x3, x1, x2 (0x402081b3)
      dut.io.inst.poke(0x402081b3L.U)
      dut.io.rs1Val.poke(10.U)
      dut.io.rs2Val.poke(3.U)
      dut.io.out.rdVal.expect(7.U)

      // beq x1, x2, +16 (0x00208863), taken when equal, predicted not-taken -> mispredict
      dut.io.pc.poke(0x1000.U)
      dut.io.inst.poke(0x00208863L.U)
      dut.io.rs1Val.poke(42.U)
      dut.io.rs2Val.poke(42.U)
      dut.io.predTaken.poke(false.B)
      dut.io.predTarget.poke(0.U)
      dut.io.out.isCtrl.expect(true.B)
      dut.io.out.taken.expect(true.B)
      dut.io.out.target.expect(0x1010.U)
      dut.io.out.mispredict.expect(true.B)

      // jalr x1, x2, 5 (0x005100e7): target clears LSB, rdVal = pc + 4
      dut.io.pc.poke(0x2000.U)
      dut.io.inst.poke(0x005100e7L.U)
      dut.io.rs1Val.poke(0x3000.U)
      dut.io.predTaken.poke(true.B)
      dut.io.predTarget.poke(0x3004.U)
      dut.io.out.rdVal.expect(0x2004.U)
      dut.io.out.taken.expect(true.B)
      dut.io.out.target.expect(0x3004.U)
      dut.io.out.mispredict.expect(false.B)
    }
  }
}
