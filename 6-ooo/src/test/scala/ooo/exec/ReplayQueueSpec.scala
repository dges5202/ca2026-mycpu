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
    if (valid) {
      dut.io.push(p).bits.poke(0.U.asTypeOf(new MicroOp))
      dut.io.push(p).bits.valid.poke(true.B)
      dut.io.push(p).bits.robTag.poke(tag.U)
      dut.io.push(p).bits.pc.poke((0x1000 + tag * 4).U)
      dut.io.push(p).bits.hasRd.poke(false.B)
    }
  }

  "ReplayQueue" should "replay only uops younger than the miss tag" in {
    simulate(new ReplayQueue) { dut =>
      dut.io.missValid.poke(false.B)
      dut.io.missTag.poke(0.U)
      dut.io.deqReady.poke(false.B)
      pokePush(dut, 0, 0, false)
      pokePush(dut, 1, 0, false)
      dut.clock.step()

      // Push tags 1,2 then 3,4 (load will be tag 2)
      pokePush(dut, 0, 1)
      pokePush(dut, 1, 2)
      dut.clock.step()
      pokePush(dut, 0, 3)
      pokePush(dut, 1, 4)
      dut.clock.step()
      pokePush(dut, 0, 0, false)
      pokePush(dut, 1, 0, false)

      dut.io.missValid.poke(true.B)
      dut.io.missTag.poke(2.U) // younger: 3,4
      dut.io.replayFireCount.expect(2.U)
      dut.clock.step()
      dut.io.missValid.poke(false.B)

      dut.io.busy.expect(true.B)
      dut.io.deqReady.poke(true.B)
      dut.io.deq(0).valid.expect(true.B)
      dut.io.deq(0).bits.robTag.expect(3.U)
      dut.io.deq(1).valid.expect(true.B)
      dut.io.deq(1).bits.robTag.expect(4.U)
      dut.clock.step()
      dut.io.busy.expect(false.B)
    }
  }
}
