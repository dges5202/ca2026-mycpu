// SPDX-License-Identifier: MIT
package ooo.frontend

import chisel3._
import chisel3.simulator.scalatest.ChiselSim
import ooo.config.CoreConfig
import org.scalatest.flatspec.AnyFlatSpec

/** `ghPerSlot` (I-23, D-113): slot i of a group must predict as the same branch alone in slot 0 would, with the conditional branches
  * before it in the group already in the history as not taken. With the switch off every slot uses the group's history.
  */
class SlotHistorySpec extends AnyFlatSpec with ChiselSim {
  for (name <- Seq("Width4Slot", "TageWidth4Slot", "Width4")) name should "look each slot up with the right history" in {
    implicit val c: CoreConfig = CoreConfig.named(name)
    val rnd  = new scala.util.Random(11)
    val mask = (BigInt(1) << c.historyBits) - 1
    simulate(new BranchPredictor) { dut =>
      val io = dut.io
      io.lookupEn.foreach(_.poke(true.B)); io.lookupFire.poke(false.B); io.lineValid.foreach(_.poke(false.B))
      io.ifStallPrev.poke(false.B); io.ghRestoreShift.poke(false.B); io.lookupPc.foreach(_.poke(0.U))
      io.lineKeep.poke(true.B); for (v <- Seq(io.nextPcFire, io.nextPcHold, io.slotPc)) v.foreach(_.poke(0.U))
      // the tables read a cycle early: the next PC goes in before the clock edge, the PC itself after it
      def early(i: Int, pc: Int): Unit = for (v <- Seq(io.nextPcFire, io.nextPcHold, io.slotPc)) v(i).poke(pc.U)
      io.rasRestore.valid.poke(false.B); io.rasRestore.bits.poke(0.U.asTypeOf(new ooo.common.RasSnapshot))
      io.rasPush.valid.poke(false.B); io.rasPush.bits.poke(0.U); io.rasPop.poke(false.B)
      io.ghRestore.valid.poke(true.B); io.ghRestore.bits.poke(0.U)
      for (u <- io.upd) { u.valid.poke(false.B); u.bits.poke(0.U.asTypeOf(new BrResult)) }

      // Few histories and 32 instructions, three of four of them branches or jumps, so that the tables are well filled.
      def history(): BigInt = BigInt(rnd.nextInt(64))
      val kind = Array.fill(32)(rnd.nextInt(8)) // 0, 1: no branch; 2: a jump; else a conditional branch
      for (_ <- 0 until 6000) {
        val k = rnd.nextInt(32)
        val u = io.upd(0)
        u.valid.poke((kind(k) >= 2).B)
        u.bits.pc.poke((0x1000 + 4 * k).U); u.bits.target.poke(0x1800.U)
        u.bits.isCond.poke((kind(k) > 2).B); u.bits.taken.poke((kind(k) == 2 || rnd.nextBoolean()).B)
        u.bits.gh.poke(history().U); u.bits.phtPrev.poke(rnd.nextInt(4).U); u.bits.misp.poke(rnd.nextBoolean().B)
        dut.clock.step()
      }
      io.upd(0).valid.poke(false.B)
      dut.clock.step(40) // the training queues run empty

      def setHistory(h: BigInt): Unit = { io.ghRestore.bits.poke(h.U); dut.clock.step() }
      var shiftedSlots, changed = 0
      for (_ <- 0 until 400) {
        val h     = history()
        val first = rnd.nextInt(32 - c.fetchWidth)
        val valid = 1 + rnd.nextInt(c.fetchWidth) // words the line has
        for (i <- 0 until c.fetchWidth) early(i, 0x1000 + 4 * (first + i))
        setHistory(h)
        for (i <- 0 until c.fetchWidth) {
          io.lookupPc(i).poke((0x1000 + 4 * (first + i)).U)
          io.lineValid(i).poke((i < valid).B)
        }
        val taken  = (0 until valid).map(i => io.predTaken(i).peek().litToBoolean)
        val before = (0 until valid).map(i => (0 until i).count(j => kind(first + j) > 2))
        val want   = before.map(n => if (c.ghPerSlot) (h << n) & mask else h)
        for (i <- 0 until valid) {
          io.predValid(i).expect((kind(first + i) >= 2).B)
          io.ghSnap(i).expect(want(i).U)
        }
        for (i <- 0 until valid) {
          early(0, 0x1000 + 4 * (first + i))
          setHistory(want(i))
          io.lookupPc(0).poke((0x1000 + 4 * (first + i)).U)
          io.predTaken(0).expect(taken(i).B, s"slot $i, history $h")
          if (before(i) > 0) {
            shiftedSlots += 1
            setHistory(h)
            if (io.predTaken(0).peek().litToBoolean != taken(i)) changed += 1
          }
        }
      }
      assert(shiftedSlots > 200)
      assert((changed > 20) == c.ghPerSlot, s"$changed slots predict otherwise than with the group's history")
    }
  }
}
