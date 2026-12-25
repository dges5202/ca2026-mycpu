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
    dut.io.trap.irqCause.poke(0.U)
    dut.io.trap.epc.poke(0.U)
    dut.io.trap.tval.poke(0.U)
    dut.io.mret.valid.poke(false.B)
    dut.io.msip.poke(false.B)
    dut.io.mtip.poke(false.B)
    dut.io.meip.poke(false.B)
    dut.io.time.poke(0.U)
    dut.io.retired.poke(false.B)
    dut.io.retireCount.poke(0.U)
    dut.io.events.foreach(_.poke(0.U))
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

  it should "add any event to any of the 29 counters, by more than one per cycle (D-116)" in {
    simulate(new CsrFile(0x1000)) { dut =>
      idle(dut)
      val rnd = new scala.util.Random(3)
      def csrrw(addr: Int, v: BigInt): BigInt = {
        dut.io.csr.cmd.valid.poke(true.B)
        dut.io.csr.cmd.bits.op.poke(CsrOp.Rw)
        dut.io.csr.cmd.bits.addr.poke(addr.U)
        dut.io.csr.cmd.bits.rs1.poke(1.U)
        dut.io.csr.cmd.bits.rs1_data.poke(v.U)
        dut.io.csr.illegal.expect(false.B)
        val old = dut.io.csr.rdata.peek().litValue
        dut.clock.step()
        dut.io.csr.cmd.valid.poke(false.B)
        old
      }
      val all = (BigInt(1) << 32) - 1
      csrrw(Csr.Mcountinhibit, all)
      assert(csrrw(Csr.Mcountinhibit, all) == all - 2, "every counter can stop")
      // 24 to 31: no such event; 33, 65, 129 and 255 are 1 + 32 k and 31 + 224: they must not alias event 1 (D-133: 8-bit field)
      val event = Seq.tabulate(29) { i =>
        if (i < 8) 24 + i else if (i < 12) Seq(33, 65, 129, 255)(i - 8) else rnd.nextInt(CoreEvents.count)
      }
      for (i <- 0 until 29) csrrw(Csr.mhpmevent(3 + i), event(i) + 256) // bits above the field are ignored
      val sum = Array.fill(32)(0)
      csrrw(Csr.Mcountinhibit, 0)
      for (_ <- 0 until 300) {
        for (e <- 0 until CoreEvents.count) {
          val n = rnd.nextInt(8)
          dut.io.events(e).poke(n.U)
          if (e > 0) sum(e) += n // event 0 is none
        }
        dut.clock.step()
      }
      dut.io.events.foreach(_.poke(0.U))
      for (i <- 0 until 29) {
        assert(csrrw(Csr.mhpmcounter(3 + i), 0) == (if (event(i) < CoreEvents.count) sum(event(i)) else 0), s"mhpmcounter${3 + i}, event ${event(i)}")
        assert(csrrw(Csr.mhpmevent(3 + i), 0) == event(i))
      }
    }
  }

  it should "count an instruction that writes mcountinhibit by the old value, though it retires later" in {
    simulate(new CsrFile(0x1000)) { dut =>
      idle(dut)
      def writeInhibit(v: Int): Unit = { // in EX; the writer retires 3 cycles later, and then 2 others
        dut.io.csr.cmd.valid.poke(true.B)
        dut.io.csr.cmd.bits.op.poke(CsrOp.Rw)
        dut.io.csr.cmd.bits.addr.poke(Csr.Mcountinhibit.U)
        dut.io.csr.cmd.bits.rs1.poke(1.U)
        dut.io.csr.cmd.bits.rs1_data.poke(v.U)
        dut.clock.step()
        dut.io.csr.cmd.valid.poke(false.B)
        dut.clock.step(2)
        for (n <- Seq(1, 2)) {
          dut.io.retired.poke(true.B)
          dut.io.retireCount.poke(n.U)
          dut.clock.step()
        }
        dut.io.retired.poke(false.B)
        dut.io.retireCount.poke(0.U)
      }
      writeInhibit(4) // counted, the 2 after it are not
      dut.io.minstret_value.expect(1.U)
      writeInhibit(0) // not counted, the 2 after it are
      dut.io.minstret_value.expect(3.U)
    }
  }

  it should "have no programmable counter with programmable = 0 (synthesis)" in {
    simulate(new CsrFile(0x1000, programmable = 0)) { dut =>
      idle(dut)
      dut.io.events.foreach(_.poke(1.U))
      dut.io.csr.cmd.valid.poke(true.B)
      dut.io.csr.cmd.bits.rs1_data.poke(1.U)
      for (a <- Seq(Csr.mhpmevent(3), Csr.mhpmcounter(3), Csr.mhpmcounter(31))) {
        dut.io.csr.cmd.bits.addr.poke(a.U)
        dut.clock.step(2)
        dut.io.csr.rdata.expect(0.U)
        dut.io.csr.illegal.expect(false.B)
      }
    }
  }
}
