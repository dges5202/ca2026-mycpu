// SPDX-License-Identifier: MIT
package ooo.commit

import chisel3._
import chisel3.simulator.scalatest.ChiselSim
import ooo.common.{RasSnapshot, UndoRecord}
import ooo.config.CoreConfig
import ooo.rename.RenameMap
import org.scalatest.flatspec.AnyFlatSpec

class RecoverySpec extends AnyFlatSpec with ChiselSim {
  implicit val c: CoreConfig = CoreConfig.RsdMatched

  behavior of "RecoveryManager"

  it should "report penalty and drain undo records" in {
    simulate(new RecoveryManager) { dut =>
      dut.io.start.valid.poke(false.B)
      dut.io.start.bits.target.poke(0.U)
      dut.io.start.bits.gh.poke(0.U)
      dut.io.start.bits.youngerCount.poke(0.U)
      dut.io.start.bits.ras.poke(0.U.asTypeOf(new RasSnapshot))
      dut.io.undoIn.foreach(_.poke(0.U.asTypeOf(new UndoRecord)))

      // 5 younger → ceil(5/2)=3 walk cycles after start? start with remain=5, busy;
      // cycle1: undo 2 remain 3; cycle2: undo 2 remain 1; cycle3: undo 1 remain 0 → penalty
      dut.io.start.valid.poke(true.B)
      dut.io.start.bits.target.poke(0x3000.U)
      dut.io.start.bits.gh.poke(0x2a.U)
      dut.io.start.bits.youngerCount.poke(5.U)
      dut.io.redirect.valid.expect(true.B)
      dut.io.redirect.target.expect(0x3000.U)
      dut.io.ghRestore.valid.expect(true.B)
      dut.io.ghRestore.bits.expect(0x2a.U)
      dut.clock.step(1)
      dut.io.start.valid.poke(false.B)

      var steps = 0
      while (dut.io.busy.peek().litToBoolean && steps < 8) {
        for (i <- 0 until c.renameWidth) {
          dut.io.undoIn(i).valid.poke(true.B)
          dut.io.undoIn(i).lrd.poke((i + 1).U)
          dut.io.undoIn(i).stalePrd.poke((10 + i).U)
          dut.io.undoIn(i).prd.poke((40 + i).U)
        }
        dut.clock.step(1)
        steps += 1
      }
      assert(steps >= 2)
      dut.io.busy.expect(false.B)
      // last cycle should have pulsed penaltyValid — check lastPenalty after done
      val pen = dut.io.lastPenalty.peek().litValue
      assert(pen >= 3 && pen <= 5, s"unexpected penalty $pen after $steps steps")
    }
  }

  it should "undo RenameMap via walk records" in {
    simulate(new Module {
      val io = IO(new Bundle {
        val remapFire = Input(Bool())
        val lrd       = Input(UInt(5.W))
        val prd       = Input(UInt(c.prfIdxBits.W))
        val startUndo = Input(Bool())
        val mapReadLrd = Input(UInt(5.W))
        val mapPrs     = Output(UInt(c.prfIdxBits.W))
        val busy       = Output(Bool())
        val penalty    = Output(UInt(16.W))
      })
      val rat = Module(new RenameMap)
      val rec = Module(new RecoveryManager)
      for (i <- 0 until c.renameWidth) {
        if (i == 0) {
          rat.io.remapFire(i) := io.remapFire
          rat.io.lrd(i)       := io.lrd
          rat.io.prd(i)       := io.prd
          rat.io.lrs1(i)      := io.mapReadLrd
        } else {
          rat.io.remapFire(i) := false.B
          rat.io.lrd(i)       := 0.U
          rat.io.prd(i)       := 0.U
          rat.io.lrs1(i)      := 0.U
        }
        rat.io.lrs2(i)     := 0.U
        rat.io.undoFire(i) := rec.io.undoOut(i).valid
        rat.io.undoLrd(i)  := rec.io.undoOut(i).lrd
        rat.io.undoPrd(i)  := rec.io.undoOut(i).stalePrd
      }
      rec.io.start.valid := io.startUndo
      rec.io.start.bits.target := 0x1000.U
      rec.io.start.bits.gh := 0.U
      rec.io.start.bits.ras := 0.U.asTypeOf(new RasSnapshot)
      rec.io.start.bits.youngerCount := 1.U
      rec.io.undoIn(0).valid    := rec.io.busy
      rec.io.undoIn(0).lrd      := io.lrd
      rec.io.undoIn(0).stalePrd := 1.U // original arch map for x1
      rec.io.undoIn(0).prd      := io.prd
      for (i <- 1 until c.renameWidth) {
        rec.io.undoIn(i) := 0.U.asTypeOf(new UndoRecord)
      }
      io.mapPrs  := rat.io.prs1(0)
      io.busy    := rec.io.busy
      io.penalty := rec.io.lastPenalty
    }) { dut =>
      dut.io.remapFire.poke(false.B)
      dut.io.startUndo.poke(false.B)
      dut.io.lrd.poke(1.U)
      dut.io.prd.poke(40.U)
      dut.io.mapReadLrd.poke(1.U)

      // remap x1 <- p40
      dut.io.remapFire.poke(true.B)
      dut.clock.step(1)
      dut.io.remapFire.poke(false.B)
      dut.io.mapPrs.expect(40.U)

      dut.io.startUndo.poke(true.B)
      dut.clock.step(1)
      dut.io.startUndo.poke(false.B)
      var s = 0
      while (dut.io.busy.peek().litToBoolean && s < 4) {
        dut.clock.step(1)
        s += 1
      }
      dut.io.mapPrs.expect(1.U)
    }
  }
}
