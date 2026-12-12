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

  it should "execute a BNE countdown loop with branch mispredict recovery" in {
    // 0x1000: addi x1, x0, 3      (0x00300093)  // n = 3
    // 0x1004: addi x2, x0, 0      (0x00000113)  // sum = 0
    // 0x1008: add  x2, x2, x1     (0x00110133)  // sum += n
    // 0x100c: addi x1, x1, -1     (0xfff08093)  // n -= 1
    // 0x1010: bne  x1, x0, -8     (0xfe009ce3)  // if (n != 0) goto 0x1008
    // 0x1014: addi x3, x2, 100    (0x06410193)  // x3 = sum + 100 = 106
    // 0x1018: nop                 (0x00000013)
    // 0x101c: nop                 (0x00000013)
    val prog = Seq(
      BigInt("00300093", 16),
      BigInt("00000113", 16),
      BigInt("00110133", 16),
      BigInt("fff08093", 16),
      BigInt("fe009ce3", 16),
      BigInt("06410193", 16),
      BigInt("00000013", 16),
      BigInt("00000013", 16)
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
      for (_ <- 0 until 80 if commits.size < 12) {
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
        (0x1000L, 1, 3L),
        (0x1004L, 2, 0L),
        (0x1008L, 2, 3L),
        (0x100cL, 1, 2L),
        (0x1010L, 0, 0L),
        (0x1008L, 2, 5L),
        (0x100cL, 1, 1L),
        (0x1010L, 0, 0L),
        (0x1008L, 2, 6L),
        (0x100cL, 1, 0L),
        (0x1010L, 0, 0L),
        (0x1014L, 3, 106L)
      )
      assert(commits.take(12).toSeq == expected, s"Got commits: ${commits.take(12)}")
    }
  }

  it should "restore RAS on EX mispredict after a wrong-path call (D-073)" in {
    // 0x1000: jal  ra, callee (+8)     — push return 0x1004
    // 0x1004: addi x3, x0, 99          — success marker after correct return
    // 0x1008: beq  x0, x0, ok (+12)    — always taken; cold BTB => predicted NT
    // 0x100c: jal  ra, +4              — wrong-path call poisons RAS unless restored
    // 0x1010: nop
    // 0x1014: jalr x0, 0(ra)           — ret; must land on 0x1004, not the poison
    // 0x1018: nop
    // 0x101c: nop
    val prog = Seq(
      BigInt("008000ef", 16),
      BigInt("06300193", 16),
      BigInt("00000663", 16),
      BigInt("004000ef", 16),
      BigInt("00000013", 16),
      BigInt("00008067", 16),
      BigInt("00000013", 16),
      BigInt("00000013", 16)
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
      for (_ <- 0 until 80 if !commits.exists(c => c._1 == 0x1004L && c._2 == 3)) {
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

      assert(
        commits.exists { case (pc, rd, rdVal) => pc == 0x1004L && rd == 3 && rdVal == 99L },
        s"Expected commit of addi x3,99 at 0x1004 after RAS-restored return; got: $commits"
      )
      assert(
        !commits.exists { case (pc, _, _) => pc == 0x100cL },
        s"Wrong-path call at 0x100c must not commit; got: $commits"
      )
    }
  }
}
