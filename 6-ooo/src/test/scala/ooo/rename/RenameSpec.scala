// SPDX-License-Identifier: MIT
package ooo.rename

import chisel3._
import chisel3.simulator.scalatest.ChiselSim
import ooo.common.MicroOp
import ooo.config.CoreConfig
import org.scalatest.flatspec.AnyFlatSpec

class RenameSpec extends AnyFlatSpec with ChiselSim {
  implicit val c: CoreConfig = ooo.TestConfig.base

  behavior of "RenameMap"

  it should "bypass RAW within a rename group" in {
    simulate(new RenameMap) { dut =>
      // slot0: write x1 <- p32; slot1: read x1 as rs1 → should see p32
      dut.io.remapFire(0).poke(true.B)
      dut.io.remapFire(1).poke(false.B)
      dut.io.lrd(0).poke(1.U)
      dut.io.prd(0).poke(32.U)
      dut.io.lrd(1).poke(0.U)
      dut.io.prd(1).poke(0.U)
      dut.io.lrs1(0).poke(0.U)
      dut.io.lrs2(0).poke(0.U)
      dut.io.lrs1(1).poke(1.U)
      dut.io.lrs2(1).poke(0.U)
      dut.io.undoFire.foreach(_.poke(false.B))
      dut.io.undoLrd.foreach(_.poke(0.U))
      dut.io.undoPrd.foreach(_.poke(0.U))

      dut.io.prs1(1).expect(32.U)
      dut.io.stalePrd(0).expect(1.U) // initial map x1→1
      dut.clock.step(1)
      // after write, map(x1)=32
      dut.io.remapFire.foreach(_.poke(false.B))
      dut.io.lrs1(0).poke(1.U)
      dut.io.prs1(0).expect(32.U)
    }
  }

  behavior of "RenameStage"

  it should "allocate distinct phys regs and chain RAW" in {
    simulate(new Module {
      val io = IO(new Bundle {
        val in    = Input(Vec(c.renameWidth, new MicroOp))
        val out   = Output(Vec(c.renameWidth, new MicroOp))
        val ready = Output(Bool())
        val stall = Input(Bool())
      })
      val ren = Module(new RenameStage)
      ren.io.in    := io.in
      ren.io.stall := io.stall
      ren.io.undo.foreach(_ := 0.U.asTypeOf(new ooo.common.UndoRecord))
      ren.io.commit.foreach { slot =>
        slot.valid := false.B
        slot.bits  := 0.U.asTypeOf(new ooo.common.CommitRecord()(c))
      }
      io.out   := ren.io.out
      io.ready := ren.io.ready
    }) { dut =>
      dut.io.stall.poke(false.B)
      for (i <- 0 until c.renameWidth) {
        dut.io.in(i).poke(0.U.asTypeOf(new MicroOp))
      }
      // the free list is filled one row a cycle after reset
      dut.reset.poke(true.B); dut.clock.step(); dut.reset.poke(false.B); dut.clock.step(64)
      // addi x1, x0, 1 ; add x2, x1, x0  (second consumes first's dest)
      dut.io.in(0).valid.poke(true.B)
      dut.io.in(0).hasRd.poke(true.B)
      dut.io.in(0).lrd.poke(1.U)
      dut.io.in(0).hasRs1.poke(true.B)
      dut.io.in(0).lrs1.poke(0.U)

      dut.io.in(1).valid.poke(true.B)
      dut.io.in(1).hasRd.poke(true.B)
      dut.io.in(1).lrd.poke(2.U)
      dut.io.in(1).hasRs1.poke(true.B)
      dut.io.in(1).lrs1.poke(1.U)

      dut.io.ready.expect(true.B)
      val p0 = dut.io.out(0).prd.peek().litValue
      val p1 = dut.io.out(1).prd.peek().litValue
      assert(p0 != p1)
      assert(p0 >= 32) // free pool starts at archRegs
      dut.io.out(1).prs1.expect(p0.U)
      dut.io.out(0).stalePrd.expect(1.U)
    }
  }
}
