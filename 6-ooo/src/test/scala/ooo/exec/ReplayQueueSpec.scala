// SPDX-License-Identifier: MIT
package ooo.exec

import chisel3._
import chisel3.simulator.scalatest.ChiselSim
import ooo.common.MicroOp
import ooo.config.CoreConfig
import org.scalatest.flatspec.AnyFlatSpec

class ReplayQueueSpec extends AnyFlatSpec with ChiselSim {
  implicit val c: CoreConfig = CoreConfig.RsdMatched.copy(replayEntries = 8)

  private def pokePush(dut: ReplayQueue, p: Int, tag: Int, valid: Boolean = true): Unit = {
    dut.io.push(p).valid.poke(valid.B)
    dut.io.push(p).bits.poke(0.U.asTypeOf(new MicroOp))
    if (valid) {
      dut.io.push(p).bits.valid.poke(true.B)
      dut.io.push(p).bits.robTag.poke(tag.U)
      dut.io.push(p).bits.pc.poke((0x1000 + tag * 4).U)
    }
  }

  private def idle(dut: ReplayQueue): Unit = {
    dut.io.missValid.poke(false.B)
    dut.io.missTag.poke(0.U)
    dut.io.deqReady.poke(false.B)
    dut.io.flush.valid.poke(false.B)
    dut.io.flush.bits.poke(0.U)
    pokePush(dut, 0, 0, false)
    pokePush(dut, 1, 0, false)
  }

  "ReplayQueue" should "squash only last-cycle issues younger than the missed load" in {
    simulate(new ReplayQueue) { dut =>
      idle(dut)
      dut.clock.step()

      // Earlier issue (tag 5): not in the window
      pokePush(dut, 0, 5)
      dut.clock.step()
      // Issue cycle t+1: tag 1 (older than load 2) and tag 3 (younger)
      pokePush(dut, 0, 1)
      pokePush(dut, 1, 3)
      dut.clock.step()
      idle(dut)

      dut.io.missValid.poke(true.B)
      dut.io.missTag.poke(2.U)
      dut.io.suspects(0).valid.expect(false.B)
      dut.io.suspects(1).valid.expect(true.B)
      dut.io.suspects(1).bits.robTag.expect(3.U)
      dut.io.replayFireCount.expect(1.U)
      dut.clock.step()
      idle(dut)

      dut.io.busy.expect(true.B)
      dut.io.deqReady.poke(true.B)
      dut.io.deq(0).valid.expect(true.B)
      dut.io.deq(0).bits.robTag.expect(3.U)
      dut.io.deq(1).valid.expect(false.B)
      dut.clock.step()
      idle(dut)
      dut.io.busy.expect(false.B)
    }
  }

  it should "drop flushed uops from the window and from the drain" in {
    simulate(new ReplayQueue) { dut =>
      idle(dut)
      dut.clock.step()
      pokePush(dut, 0, 3)
      pokePush(dut, 1, 4)
      dut.clock.step()
      idle(dut)
      // Miss on load 2 while a flush kills everything younger than 3
      dut.io.missValid.poke(true.B)
      dut.io.missTag.poke(2.U)
      dut.io.flush.valid.poke(true.B)
      dut.io.flush.bits.poke(3.U)
      dut.io.suspects(0).valid.expect(true.B)
      dut.io.suspects(1).valid.expect(false.B)
      dut.clock.step()
      idle(dut)
      dut.io.busy.expect(true.B)

      // Flush before dequeue drops tag 3 too
      dut.io.flush.valid.poke(true.B)
      dut.io.flush.bits.poke(2.U)
      dut.io.deqReady.poke(true.B)
      dut.io.deq(0).valid.expect(false.B)
      dut.clock.step()
      idle(dut)
      dut.io.busy.expect(false.B)
    }
  }
}
