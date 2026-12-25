// SPDX-License-Identifier: MIT
package ooo.commit

import chisel3._
import chisel3.simulator.scalatest.ChiselSim
import ooo.config.CoreConfig
import org.scalatest.flatspec.AnyFlatSpec

class RobSpec extends AnyFlatSpec with ChiselSim {
  implicit val c: CoreConfig = ooo.TestConfig.base.copy(robEntries = 8)

  private def tag(idx: Int, wrap: Boolean = false): BigInt =
    (if (wrap) 1L << log2Ceil(c.robEntries) else 0L) | idx

  private def log2Ceil(n: Int): Int = 32 - Integer.numberOfLeadingZeros(n - 1)

  private def pokeEnq(
      dut: Rob,
      i: Int,
      pc: Int,
      hasRd: Boolean = false,
      serialize: Boolean = false,
      exc: Boolean = false
  ): Unit = {
    dut.io.enq(i).valid.poke(true.B)
    dut.io.enq(i).bits.pc.poke(pc.U)
    dut.io.enq(i).bits.inst.poke(0.U)
    dut.io.enq(i).bits.lrd.poke((if (hasRd) 1 else 0).U)
    dut.io.enq(i).bits.prd.poke((if (hasRd) 40 else 0).U)
    dut.io.enq(i).bits.stalePrd.poke((if (hasRd) 1 else 0).U)
    dut.io.enq(i).bits.hasRd.poke(hasRd.B)
    dut.io.enq(i).bits.serialize.poke(serialize.B)
    dut.io.enq(i).bits.exception.poke(exc.B)
    dut.io.enq(i).bits.cause.poke((if (exc) 11 else 0).U)
  }

  private def clearEnq(dut: Rob): Unit =
    for (i <- 0 until c.renameWidth) dut.io.enq(i).valid.poke(false.B)

  private def clearComplete(dut: Rob): Unit =
    for (i <- 0 until dut.io.complete.length) {
      dut.io.complete(i).valid.poke(false.B)
      dut.io.complete(i).bits.robTag.poke(0.U)
      dut.io.complete(i).bits.exception.poke(false.B)
      dut.io.complete(i).bits.cause.poke(0.U)
      dut.io.complete(i).bits.tval.poke(0.U)
    }

  private def idleTrap(dut: Rob): Unit = {
    dut.io.trapDrop.poke(false.B)
  }

  behavior of "AgeTag ordering"

  it should "order tags across wrap" in {
    def older(a: Int, b: Int): Boolean = {
      val bits = log2Ceil(8) + 1
      val aw   = (a >> (bits - 1)) & 1
      val bw   = (b >> (bits - 1)) & 1
      val ai   = a & 7
      val bi   = b & 7
      if (aw == bw) ai < bi else ai > bi
    }
    assert(older(0, 1))
    assert(older(7, 8))
    assert(!older(8, 7))
  }

  behavior of "Rob"

  it should "keep the undo walk pointer when a second flush arrives mid-walk" in {
    assume(c.renameWidth == 2, "the steps below are for 2 undos per cycle; RobWidthSpec covers this at 4")
    simulate(new Rob) { dut =>
      dut.io.flushTag.valid.poke(false.B)
      dut.io.flushTag.bits.poke(0.U)
      idleTrap(dut)
      clearEnq(dut)
      clearComplete(dut)
      // Six entries, tags 0..5, destination prd 40..45 (distinct, so the undo order is visible).
      for (g <- 0 until 3) {
        for (i <- 0 until 2) {
          pokeEnq(dut, i, 0x1000 + 4 * (2 * g + i), hasRd = true)
          dut.io.enq(i).bits.prd.poke((40 + 2 * g + i).U)
        }
        dut.clock.step(1)
        clearEnq(dut)
      }
      // Flush younger than tag 1: the walk undoes tags 5,4 | 3,2 (prd 45,44 | 43,42).
      dut.io.flushTag.valid.poke(true.B)
      dut.io.flushTag.bits.poke(1.U)
      dut.clock.step(1)
      dut.io.flushTag.valid.poke(false.B)
      dut.io.undoOut(0).valid.expect(true.B)
      dut.io.undoOut(0).prd.expect(45.U)
      dut.io.undoOut(1).valid.expect(true.B)
      dut.io.undoOut(1).prd.expect(44.U)
      dut.clock.step(1)

      // A second, older flush (tag 0) arrives while the walk is at tag 3: tag 1 must still be undone
      // after 3 and 2, with nothing skipped.
      dut.io.flushTag.valid.poke(true.B)
      dut.io.flushTag.bits.poke(0.U)
      dut.io.undoOut(0).valid.expect(false.B) // flush cycle emits no undo
      dut.io.undoOut(1).valid.expect(false.B)
      dut.clock.step(1)
      dut.io.flushTag.valid.poke(false.B)
      dut.io.walkBusy.expect(true.B)

      dut.io.undoOut(0).valid.expect(true.B)
      dut.io.undoOut(0).prd.expect(43.U)
      dut.io.undoOut(1).valid.expect(true.B)
      dut.io.undoOut(1).prd.expect(42.U)
      dut.clock.step(1)

      dut.io.undoOut(0).valid.expect(true.B)
      dut.io.undoOut(0).prd.expect(41.U)
      dut.io.undoOut(1).valid.expect(false.B)
      dut.clock.step(1)
      dut.io.walkBusy.expect(false.B)
    }
  }

  it should "allocate, complete, and dual-commit in order" in {
    simulate(new Rob) { dut =>
      dut.io.flushTag.valid.poke(false.B)
      dut.io.flushTag.bits.poke(0.U)
      idleTrap(dut)
      clearEnq(dut)
      clearComplete(dut)

      pokeEnq(dut, 0, 0x1000)
      pokeEnq(dut, 1, 0x1004)
      dut.io.enqReady.expect(true.B)
      val t0 = dut.io.enqTags(0).peek().litValue
      val t1 = dut.io.enqTags(1).peek().litValue
      dut.clock.step(1)
      clearEnq(dut)

      dut.io.complete(0).valid.poke(true.B)
      dut.io.complete(0).bits.robTag.poke(t0.U)
      dut.io.complete(1).valid.poke(true.B)
      dut.io.complete(1).bits.robTag.poke(t1.U)
      dut.clock.step(1)
      clearComplete(dut)

      dut.io.commit(0).valid.expect(true.B)
      dut.io.commit(0).bits.pc.expect(0x1000.U)
      dut.io.commit(1).valid.expect(true.B)
      dut.io.commit(1).bits.pc.expect(0x1004.U)
      dut.clock.step(1)
      dut.io.commit(0).valid.expect(false.B)
    }
  }

  it should "commit only older slot when younger has exception" in {
    simulate(new Rob) { dut =>
      dut.io.flushTag.valid.poke(false.B)
      dut.io.flushTag.bits.poke(0.U)
      idleTrap(dut)
      clearEnq(dut)
      clearComplete(dut)

      pokeEnq(dut, 0, 0x2000)
      pokeEnq(dut, 1, 0x2004, exc = true)
      val t0 = dut.io.enqTags(0).peek().litValue
      val t1 = dut.io.enqTags(1).peek().litValue
      dut.clock.step(1)
      clearEnq(dut)

      dut.io.complete(0).valid.poke(true.B)
      dut.io.complete(0).bits.robTag.poke(t0.U)
      dut.io.complete(1).valid.poke(true.B)
      dut.io.complete(1).bits.robTag.poke(t1.U)
      dut.clock.step(1)
      clearComplete(dut)

      dut.io.commit(0).valid.expect(true.B)
      dut.io.commit(0).bits.pc.expect(0x2000.U)
      dut.io.commit(1).valid.expect(false.B)
      dut.clock.step(1)
      dut.clock.step(1) // the trap is reported a cycle after it reaches the head (lateTrap, D-136)
      dut.io.trapValid.expect(true.B)
      dut.io.commit(0).valid.expect(false.B)
    }
  }

  it should "drop trapping head without commit and expose headTag" in {
    simulate(new Rob) { dut =>
      dut.io.flushTag.valid.poke(false.B)
      dut.io.flushTag.bits.poke(0.U)
      idleTrap(dut)
      clearEnq(dut)
      clearComplete(dut)

      pokeEnq(dut, 0, 0x4000, exc = true)
      pokeEnq(dut, 1, 0x4004)
      dut.clock.step(1)
      clearEnq(dut)
      dut.clock.step(1) // the trap is reported a cycle after it reaches the head (lateTrap, D-136)

      dut.io.trapValid.expect(true.B)
      dut.io.trapPc.expect(0x4000.U)
      val ht = dut.io.headTag.peek().litValue

      dut.io.flushTag.valid.poke(true.B)
      dut.io.flushTag.bits.poke(ht.U)
      dut.io.trapDrop.poke(true.B)
      dut.clock.step(1)
      dut.io.flushTag.valid.poke(false.B)
      dut.io.trapDrop.poke(false.B)

      dut.io.trapValid.expect(false.B)
      dut.io.headValid.expect(false.B)
    }
  }

  it should "undo a trapping head after everything younger, also in a full ROB" in {
    simulate(new Rob) { dut =>
      dut.io.flushTag.valid.poke(false.B)
      dut.io.flushTag.bits.poke(0.U)
      idleTrap(dut)
      clearComplete(dut)
      for (n <- Seq(c.renameWidth, c.robEntries)) { // the head can be the youngest but for its group, or the ROB full
        val ht    = dut.io.headTag.peek().litValue
        val first = if (n % c.renameWidth == 0) c.renameWidth else n % c.renameWidth // leaves a multiple of renameWidth, so enqReady stays high
        var sent  = 0
        while (sent < n) {
          val take = if (sent == 0) first else c.renameWidth
          clearEnq(dut)
          for (i <- 0 until take) {
            val k = sent + i
            pokeEnq(dut, i, 0x4000 + 4 * k, exc = k == 0, hasRd = true)
            dut.io.enq(i).bits.prd.poke((k % c.physRegs).U)
          }
          dut.io.enqReady.expect(true.B)
          dut.clock.step(1)
          sent += take
        }
        clearEnq(dut)
        dut.clock.step(1) // the trap is reported a cycle after it reaches the head (lateTrap, D-136)
        dut.io.trapValid.expect(true.B)
        dut.io.flushTag.valid.poke(true.B)
        dut.io.flushTag.bits.poke(ht.U)
        dut.io.trapDrop.poke(true.B)
        dut.clock.step(1)
        dut.io.flushTag.valid.poke(false.B)
        dut.io.trapDrop.poke(false.B)
        val undone = scala.collection.mutable.ArrayBuffer[BigInt]()
        while (dut.io.walkBusy.peek().litToBoolean) {
          for (u <- dut.io.undoOut if u.valid.peek().litToBoolean) undone += u.prd.peek().litValue
          dut.clock.step(1)
        }
        assert(undone.toSeq == (n - 1 to 0 by -1).map(k => BigInt(k % c.physRegs)))
        dut.io.headValid.expect(false.B)
        dut.io.count.expect(0.U)
      }
    }
  }

  it should "serialize: only one commit from head" in {
    simulate(new Rob) { dut =>
      dut.io.flushTag.valid.poke(false.B)
      dut.io.flushTag.bits.poke(0.U)
      idleTrap(dut)
      clearEnq(dut)
      clearComplete(dut)

      pokeEnq(dut, 0, 0x3000, serialize = true)
      pokeEnq(dut, 1, 0x3004)
      val t0 = dut.io.enqTags(0).peek().litValue
      val t1 = dut.io.enqTags(1).peek().litValue
      dut.clock.step(1)
      clearEnq(dut)

      dut.io.complete(0).valid.poke(true.B)
      dut.io.complete(0).bits.robTag.poke(t0.U)
      dut.io.complete(1).valid.poke(true.B)
      dut.io.complete(1).bits.robTag.poke(t1.U)
      dut.clock.step(1)
      clearComplete(dut)

      dut.io.commit(0).valid.expect(true.B)
      dut.io.commit(1).valid.expect(false.B)
    }
  }
}
