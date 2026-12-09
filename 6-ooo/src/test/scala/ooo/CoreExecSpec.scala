// SPDX-License-Identifier: MIT
package ooo

import chisel3._
import chisel3.simulator.scalatest.ChiselSim
import ooo.common.{RasSnapshot, UndoRecord}
import ooo.config.CoreConfig
import org.scalatest.flatspec.AnyFlatSpec

import scala.collection.mutable.ArrayBuffer

class CoreExecSpec extends AnyFlatSpec with ChiselSim {
  implicit val c: CoreConfig = CoreConfig.RsdMatched

  "Core" should "execute RV32I ALU instructions with RAW dependencies and emit exact commitTrace" in {
    val prog = Seq(
      BigInt("00a00093", 16), // 0x1000: addi x1, x0, 10
      BigInt("02000113", 16), // 0x1004: addi x2, x0, 32
      BigInt("002081b3", 16), // 0x1008: add  x3, x1, x2  -> 42
      BigInt("40118233", 16), // 0x100c: sub  x4, x3, x1  -> 32
      BigInt("ffe20293", 16), // 0x1010: addi x5, x4, -2  -> 30
      BigInt("00000013", 16), // 0x1014: nop
      BigInt("00000013", 16), // 0x1018: nop
      BigInt("00000013", 16)  // 0x101c: nop
    )

    simulate(new Core(CoreConfig.RsdMatched, Some(prog))) { dut =>
      dut.io.hartId.poke(0.U)
      dut.io.active.poke(true.B)
      dut.io.redirect.valid.poke(false.B)
      dut.io.redirect.target.poke(0.U)
      dut.io.stall.poke(false.B)
      dut.io.recoveryStart.valid.poke(false.B)
      dut.io.recoveryStart.bits.target.poke(0.U)
      dut.io.recoveryStart.bits.gh.poke(0.U)
      dut.io.recoveryStart.bits.youngerCount.poke(0.U)
      for (i <- 0 until c.rasEntries) {
        dut.io.recoveryStart.bits.ras.stack(i).poke(0.U)
      }
      dut.io.recoveryStart.bits.ras.sp.poke(0.U)
      for (i <- 0 until c.renameWidth) {
        dut.io.recoveryUndoIn(i).valid.poke(false.B)
        dut.io.recoveryUndoIn(i).lrd.poke(0.U)
        dut.io.recoveryUndoIn(i).stalePrd.poke(0.U)
        dut.io.recoveryUndoIn(i).prd.poke(0.U)
      }

      val commits = ArrayBuffer.empty[(Long, Int, Long)]
      for (_ <- 0 until 30 if commits.size < 6) {
        dut.clock.step()
        for (i <- 0 until c.commitWidth) {
          if (dut.io.commitTrace(i).valid.peek().litToBoolean) {
            val pc    = dut.io.commitTrace(i).bits.pc.peek().litValue.toLong
            val rd    = dut.io.commitTrace(i).bits.rd.peek().litValue.toInt
            val rdVal = dut.io.commitTrace(i).bits.rdVal.peek().litValue.toLong
            commits += ((pc, rd, rdVal))
          }
        }
      }

      val expected = Seq(
        (0x1000L, 1, 10L),
        (0x1004L, 2, 32L),
        (0x1008L, 3, 42L),
        (0x100cL, 4, 32L),
        (0x1010L, 5, 30L),
        (0x1014L, 0, 0L)
      )
      assert(commits.take(6).toSeq == expected, s"Got commits: ${commits.take(6)}")
    }
  }
}
