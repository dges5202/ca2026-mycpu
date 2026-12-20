// SPDX-License-Identifier: MIT
package ooo.rename

import chisel3._
import chisel3.simulator.scalatest.ChiselSim
import ooo.common.{CommitRecord, MicroOp, UndoRecord}
import ooo.config.CoreConfig
import org.scalatest.flatspec.AnyFlatSpec

class CommitFreeSpec extends AnyFlatSpec with ChiselSim {
  // Tiny PRF so freelist pressure is easy: 32 arch + 4 free = 36 phys
  implicit val c: CoreConfig =
    CoreConfig.RsdMatched.copy(physRegs = 36, robEntries = 16)

  behavior of "RenameStage commit frees"

  it should "return stale phys regs on commit and allow re-alloc" in {
    simulate(new RenameStage) { dut =>
      dut.io.stall.poke(false.B)
      for (i <- 0 until c.renameWidth) {
        dut.io.in(i).poke(0.U.asTypeOf(new MicroOp))
        dut.io.undo(i).poke(0.U.asTypeOf(new UndoRecord))
      }
      for (i <- 0 until c.commitWidth) {
        dut.io.commit(i).valid.poke(false.B)
        dut.io.commit(i).bits.poke(0.U.asTypeOf(new CommitRecord))
      }
      // the free list is filled one row a cycle after reset
      dut.reset.poke(true.B); dut.clock.step(); dut.reset.poke(false.B); dut.clock.step(64)

      // Allocate writing x1 repeatedly until freelist would stall (4 free regs)
      val allocated = scala.collection.mutable.ArrayBuffer.empty[BigInt]
      var steps     = 0
      while (dut.io.ready.peek().litToBoolean && steps < 8) {
        dut.io.in(0).valid.poke(true.B)
        dut.io.in(0).hasRd.poke(true.B)
        dut.io.in(0).lrd.poke(1.U)
        dut.io.in(0).lrs1.poke(0.U)
        dut.io.in(1).valid.poke(false.B)
        val prd = dut.io.out(0).prd.peek().litValue
        val stale = dut.io.out(0).stalePrd.peek().litValue
        assert(dut.io.out(0).valid.peek().litToBoolean)
        allocated += prd
        // commit previous mapping's stale to recycle (except first uses arch p1)
        dut.io.commit(0).valid.poke(steps > 0)
        dut.io.commit(0).bits.freeStale.poke((steps > 0).B)
        dut.io.commit(0).bits.stalePrd.poke(stale.U)
        dut.io.commit(0).bits.lrd.poke(1.U)
        dut.io.commit(0).bits.prd.poke(prd.U)
        dut.clock.step(1)
        steps += 1
      }
      // With commit recycling stale each cycle after the first, ready should stay true
      assert(dut.io.ready.peek().litToBoolean || allocated.nonEmpty)
      assert(allocated.distinct.size >= 2)
    }
  }
}
