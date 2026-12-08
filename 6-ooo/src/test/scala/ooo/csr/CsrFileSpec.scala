// SPDX-License-Identifier: MIT
package ooo.csr

import chisel3._
import chisel3.simulator.scalatest.ChiselSim
import org.scalatest.flatspec.AnyFlatSpec

class CsrFileSpec extends AnyFlatSpec with ChiselSim {
  behavior of "CsrFile (adapted)"

  private def idle(dut: CsrFile): Unit = {
    dut.io.csr.cmd.valid.poke(false.B)
    dut.io.csr.cmd.bits.op.poke(CsrOp.Rw)
    dut.io.csr.cmd.bits.imm.poke(false.B)
    dut.io.csr.cmd.bits.addr.poke(0.U)
    dut.io.csr.cmd.bits.rs1.poke(0.U)
    dut.io.csr.cmd.bits.rs1_data.poke(0.U)
    dut.io.trap.exception.poke(false.B)
    dut.io.trap.interrupt.poke(false.B)
    dut.io.trap.cause.poke(0.U)
    dut.io.trap.epc.poke(0.U)
    dut.io.trap.tval.poke(0.U)
    dut.io.mret.valid.poke(false.B)
    dut.io.msip.poke(false.B)
    dut.io.mtip.poke(false.B)
    dut.io.meip.poke(false.B)
    dut.io.time.poke(0.U)
    dut.io.retired.poke(false.B)
    dut.io.retireCount.poke(0.U)
    for (i <- 0 until HpmEvents.count) dut.io.events(i).poke(false.B)
  }

  it should "count mcycle and multi-retire minstret; skip on trap" in {
    simulate(new CsrFile(0x1000)) { dut =>
      idle(dut)
      dut.clock.step(2)
      assert(dut.io.mcycle_value.peek().litValue == 2)

      dut.io.retired.poke(true.B)
      dut.io.retireCount.poke(2.U)
      dut.clock.step(1)
      assert(dut.io.minstret_value.peek().litValue == 2)

      dut.io.trap.exception.poke(true.B)
      dut.io.trap.epc.poke(0x1000.U)
      dut.io.trap.cause.poke(Trap.EcallM.U)
      dut.io.retireCount.poke(1.U)
      dut.clock.step(1)
      assert(dut.io.minstret_value.peek().litValue == 2)
      dut.io.trap.handler_pc.expect(0x1000.U) // mtvec reset
    }
  }

  it should "read misa via CSRRW" in {
    simulate(new CsrFile(0x1000)) { dut =>
      idle(dut)
      dut.io.csr.cmd.valid.poke(true.B)
      dut.io.csr.cmd.bits.op.poke(CsrOp.Rw)
      dut.io.csr.cmd.bits.addr.poke(Csr.Misa.U)
      dut.io.csr.cmd.bits.rs1.poke(0.U) // rd-only style read with rs1=x0 still writes for Rw...
      // Use CSRRS with rs1=0 for pure read
      dut.io.csr.cmd.bits.op.poke(CsrOp.Rs)
      dut.io.csr.cmd.bits.rs1.poke(0.U)
      val misa = dut.io.csr.rdata.peek().litValue
      assert((misa & (1L << 8)) != 0) // I
      assert((misa & (1L << 12)) != 0) // M
      dut.io.csr.illegal.expect(false.B)
    }
  }
}
