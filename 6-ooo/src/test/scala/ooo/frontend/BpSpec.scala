// SPDX-License-Identifier: MIT
package ooo.frontend

import chisel3._
import chisel3.util._
import chisel3.simulator.scalatest.ChiselSim
import ooo.config.CoreConfig
import org.scalatest.flatspec.AnyFlatSpec

class BpSpec extends AnyFlatSpec with ChiselSim {
  implicit val c: CoreConfig = ooo.TestConfig.base

  behavior of "Gshare indexing"

  it should "XOR GH into high 10 bits of PC[12:2]" in {
    // Pure Scala check of the formula
    def idx(pc: Long, gh: Int): Int = {
      val pcIdx = ((pc >> 2) & 0x7ff).toInt // 11 bits
      val high  = (pcIdx >> 1) & 0x3ff
      val low   = pcIdx & 1
      ((high ^ gh) << 1) | low
    }
    assert(idx(0x1000, 0) == ((0x1000 >> 2) & 0x7ff))
    assert(idx(0x1000, 0x3ff) != idx(0x1000, 0))
  }

  it should "reset counters to weak taken and update ±1" in {
    assume(c.predictor == "gshare", "the gshare module needs gshare's history length")
    simulate(new Gshare) { dut =>
      dut.io.lookupPc.poke(0x1000.U)
      dut.io.ghRestore.valid.poke(false.B)
      dut.io.ghRestore.bits.poke(0.U)
      dut.io.ghSpecValid.poke(false.B)
      dut.io.ghSpecTaken.poke(false.B)
      dut.io.updateValid.poke(false.B)
      dut.io.updateIdx.poke(0.U)
      dut.io.updatePrev.poke(0.U)
      dut.io.updateTaken.poke(false.B)

      dut.io.predTaken.expect(true.B) // weak taken = 2
      dut.io.phtPrev.expect(2.U)
      val i = dut.io.phtIdx.peek().litValue

      dut.io.updateValid.poke(true.B)
      dut.io.updateIdx.poke(i.U)
      dut.io.updatePrev.poke(2.U)
      dut.io.updateTaken.poke(false.B) // toward not-taken
      dut.clock.step(1)
      dut.io.updateValid.poke(false.B)

      dut.io.lookupPc.poke(0x1000.U)
      dut.io.phtPrev.expect(1.U)
      dut.io.predTaken.expect(false.B)
    }
  }

  behavior of "BTB"

  it should "hit after taken update and reconstruct target" in {
    simulate(new Btb) { dut =>
      dut.io.lookupPc.poke(0x1000.U)
      dut.io.updateValid.poke(false.B)
      dut.io.updatePc.poke(0.U)
      dut.io.updateTarget.poke(0.U)
      dut.io.updateIsCond.poke(false.B)
      dut.io.hit.expect(false.B)

      dut.io.updateValid.poke(true.B)
      dut.io.updatePc.poke(0x1000.U)
      dut.io.updateTarget.poke(0x20F0.U)
      dut.io.updateIsCond.poke(true.B)
      dut.clock.step(1)
      dut.io.updateValid.poke(false.B)

      dut.io.lookupPc.poke(0x1000.U)
      dut.io.hit.expect(true.B)
      dut.io.isCond.expect(true.B)
      // high bits from lookup PC, low 13 from entry
      val tgt = dut.io.target.peek().litValue
      assert((tgt & 0x1fff) == (0x20F0 & 0x1fff))
    }
  }

  behavior of "BranchPredictor dual-slot"

  it should "look up two PCs with shared GH" in {
    simulate(new BranchPredictor) { dut =>
      dut.io.lookupEn.foreach(_.poke(false.B))
      dut.io.lookupFire.poke(false.B)
      dut.io.lineValid.foreach(_.poke(false.B))
      dut.io.ifStallPrev.poke(false.B)
      dut.io.ghRestoreShift.poke(false.B)
      dut.io.lookupPc.foreach(_.poke(0.U))
      dut.io.ghRestore.valid.poke(false.B)
      dut.io.ghRestore.bits.poke(0.U)
      dut.io.rasRestore.valid.poke(false.B)
      dut.io.rasRestore.bits.poke(0.U.asTypeOf(new ooo.common.RasSnapshot))
      dut.io.rasPush.valid.poke(false.B)
      dut.io.rasPush.bits.poke(0.U)
      dut.io.rasPop.poke(false.B)
      dut.io.lineKeep.poke(true.B)
      for (v <- Seq(dut.io.nextPcFire, dut.io.nextPcHold, dut.io.slotPc)) v.foreach(_.poke(0.U))
      while (!dut.io.ready.peek().litToBoolean) dut.clock.step() // the tables are set one entry a cycle after reset
      for (u <- dut.io.upd) {
        u.valid.poke(false.B)
        u.bits.pc.poke(0.U)
        u.bits.target.poke(0.U)
        u.bits.taken.poke(true.B)
        u.bits.isCond.poke(true.B)
        u.bits.gh.poke(0.U)
        u.bits.phtPrev.poke(2.U)
      }

      // Train the BTB on two PCs in the same cycle: the second waits in the queue for a free cycle (RSD)
      dut.io.upd(0).valid.poke(true.B)
      dut.io.upd(0).bits.pc.poke(0x1000.U)
      dut.io.upd(0).bits.target.poke(0x1800.U)
      dut.io.upd(1).valid.poke(true.B)
      dut.io.upd(1).bits.pc.poke(0x1004.U)
      dut.io.upd(1).bits.target.poke(0x1900.U)
      // the tables read a cycle early: the next PCs go in before the clock edge
      for (v <- Seq(dut.io.nextPcFire, dut.io.nextPcHold, dut.io.slotPc)) { v(0).poke(0x1000.U); v(1).poke(0x1004.U) }
      dut.clock.step(1)
      dut.io.upd.foreach(_.valid.poke(false.B))
      dut.io.lookupEn.foreach(_.poke(true.B))
      dut.io.lineValid.foreach(_.poke(true.B))
      dut.io.lookupPc(0).poke(0x1000.U)
      dut.io.lookupPc(1).poke(0x1004.U)
      dut.io.predValid(0).expect(true.B)
      dut.io.predValid(1).expect(false.B) // still in the queue
      dut.clock.step(1)

      dut.io.lookupEn(0).poke(true.B)

      dut.io.lineValid(0).poke(true.B)
      dut.io.lookupEn(1).poke(true.B)
      dut.io.lineValid(1).poke(true.B)
      dut.io.lookupPc(0).poke(0x1000.U)
      dut.io.lookupPc(1).poke(0x1004.U)
      dut.io.predValid(0).expect(true.B)
      dut.io.predValid(1).expect(true.B)
      assert((dut.io.predTarget(0).peek().litValue & 0x1fff) == (0x1800 & 0x1fff))
      assert((dut.io.predTarget(1).peek().litValue & 0x1fff) == (0x1900 & 0x1fff))
    }
  }

  behavior of "RAS"

  it should "push/pop and restore a full snapshot" in {
    simulate(new Ras) { dut =>
      dut.io.push.valid.poke(false.B)
      dut.io.push.bits.poke(0.U)
      dut.io.pop.poke(false.B)
      dut.io.restore.valid.poke(false.B)
      dut.io.restore.bits.sp.poke(0.U)
      dut.io.restore.bits.stack.foreach(_.poke(0.U))

      dut.io.push.valid.poke(true.B)
      dut.io.push.bits.poke(0x1004.U)
      dut.clock.step(1)
      dut.io.push.bits.poke(0x2004.U)
      dut.clock.step(1)
      dut.io.push.valid.poke(false.B)
      dut.io.sp.expect(2.U)
      dut.io.peek.expect(0x2004.U)

      val snap0 = dut.io.snapshot(0).peek().litValue
      val snap1 = dut.io.snapshot(1).peek().litValue
      val sp    = dut.io.sp.peek().litValue

      dut.io.pop.poke(true.B)
      dut.clock.step(1)
      dut.io.pop.poke(false.B)
      dut.io.sp.expect(1.U)

      dut.io.restore.valid.poke(true.B)
      dut.io.restore.bits.sp.poke(sp.U)
      dut.io.restore.bits.stack(0).poke(snap0.U)
      dut.io.restore.bits.stack(1).poke(snap1.U)
      for (i <- 2 until c.rasEntries) dut.io.restore.bits.stack(i).poke(0.U)
      dut.clock.step(1)
      dut.io.restore.valid.poke(false.B)
      dut.io.sp.expect(2.U)
      dut.io.peek.expect(0x2004.U)
    }
  }

  behavior of "BTB target bits"

  it should "keep target bits [14:2] and take only the bits above from the PC, as RSD (item 0c)" in {
    simulate(new BranchPredictor) { dut =>
      dut.io.lookupEn.foreach(_.poke(false.B))
      dut.io.lookupFire.poke(false.B)
      dut.io.lineValid.foreach(_.poke(false.B))
      dut.io.ifStallPrev.poke(false.B)
      dut.io.ghRestoreShift.poke(false.B)
      dut.io.lookupPc.foreach(_.poke(0.U))
      dut.io.ghRestore.valid.poke(false.B)
      dut.io.ghRestore.bits.poke(0.U)
      dut.io.rasRestore.valid.poke(false.B)
      dut.io.rasRestore.bits.poke(0.U.asTypeOf(new ooo.common.RasSnapshot))
      dut.io.rasPush.valid.poke(false.B)
      dut.io.rasPush.bits.poke(0.U)
      dut.io.rasPop.poke(false.B)
      dut.io.lineKeep.poke(true.B)
      for (v <- Seq(dut.io.nextPcFire, dut.io.nextPcHold, dut.io.slotPc)) v.foreach(_.poke(0.U))
      while (!dut.io.ready.peek().litToBoolean) dut.clock.step() // the tables are set one entry a cycle after reset
      for (u <- dut.io.upd) {
        u.valid.poke(false.B)
        u.bits.poke(0.U.asTypeOf(new BrResult))
      }
      dut.io.upd(0).valid.poke(true.B)
      dut.io.upd(0).bits.pc.poke(0x1000.U)
      dut.io.upd(0).bits.target.poke(0x7000.U) // differs from the PC in bits 14:13
      dut.io.upd(0).bits.taken.poke(true.B)
      dut.clock.step(1)
      dut.io.upd(0).valid.poke(false.B)
      dut.io.lookupEn(0).poke(true.B)
      dut.io.lineValid(0).poke(true.B)
      dut.io.lookupPc(0).poke(0x1000.U)
      dut.io.predValid(0).expect(true.B)
      dut.io.predTarget(0).expect(0x7000.U)
    }
  }
}
