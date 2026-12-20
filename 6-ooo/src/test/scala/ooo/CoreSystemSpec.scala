// SPDX-License-Identifier: MIT
package ooo

import chisel3._
import chisel3.simulator.scalatest.ChiselSim
import ooo.config.CoreConfig
import ooo.soc.CoreSystem
import org.scalatest.flatspec.AnyFlatSpec

import scala.collection.mutable.ArrayBuffer

/** The core with T5's UART, CLINT and SimCtrl behind its device port (D-091). */
class CoreSystemSpec extends AnyFlatSpec with ChiselSim {
  implicit val c: CoreConfig = ooo.TestConfig.base
  private val nop = BigInt("00000013", 16)
  private val uartDivider = 4

  "CoreSystem" should "send a UART byte, print through SimCtrl, read mtime twice and exit" in {
    val prog = Seq(
      BigInt("10000437", 16), // 0x1000: lui  x8, 0x10000      UART
      BigInt("05a00493", 16), // 0x1004: addi x9, x0, 0x5a
      BigInt("00942023", 16), // 0x1008: sw   x9, 0(x8)        TXDATA
      BigInt("00842503", 16), // 0x100c: lw   x10, 8(x8)       STATUS: tx_ready
      BigInt("100010b7", 16), // 0x1010: lui  x1, 0x10001      SimCtrl
      BigInt("04800113", 16), // 0x1014: addi x2, x0, 'H'
      BigInt("0020a223", 16), // 0x1018: sw   x2, 4(x1)        PUTC
      BigInt("0200c237", 16), // 0x101c: lui  x4, 0x200c
      BigInt("ff822283", 16), // 0x1020: lw   x5, -8(x4)       mtime low
      BigInt("ff822303", 16), // 0x1024: lw   x6, -8(x4)       mtime low again
      BigInt("0062b3b3", 16), // 0x1028: sltu x7, x5, x6       1: mtime went on
      BigInt("0070a023", 16), // 0x102c: sw   x7, 0(x1)        EXIT
      BigInt("0000006f", 16)  // 0x1030: j    .
    ) ++ Seq.fill(8)(nop)

    simulate(new CoreSystem(c, Some(prog), uartDivider = uartDivider)) { dut =>
      dut.io.active.poke(true.B)
      dut.io.rxd.poke(true.B)
      dut.io.memInit.valid.poke(false.B)
      while (!dut.io.ready.peek().litToBoolean) dut.clock.step() // the core sets its tables after reset
      val putc  = ArrayBuffer.empty[Int]
      val txd   = ArrayBuffer.empty[Boolean]
      val loads = ArrayBuffer.empty[(Long, Long)]
      var exit  = -1
      for (_ <- 0 until 600 if exit < 0 || txd.size < 200) {
        if (dut.io.putc.valid.peek().litToBoolean) putc += dut.io.putc.bits.peek().litValue.toInt
        if (dut.io.exit.valid.peek().litToBoolean && exit < 0) exit = dut.io.exit.bits.peek().litValue.toInt
        txd += dut.io.txd.peek().litToBoolean
        for (i <- 0 until c.commitWidth) {
          if (dut.io.commitTrace(i).valid.peek().litToBoolean) {
            loads += ((dut.io.commitTrace(i).bits.pc.peek().litValue.toLong,
              dut.io.commitTrace(i).bits.rdVal.peek().litValue.toLong))
          }
        }
        dut.clock.step()
      }
      // decode the first frame on txd: start bit, then 8 data bits sampled in their middle
      val start = txd.indexOf(false)
      assert(start >= 0, "no UART frame")
      val byte = (0 until 8).map(b => if (txd(start + uartDivider * (b + 1) + uartDivider / 2)) 1 << b else 0).sum
      assert(byte == 0x5a, f"UART sent 0x$byte%02x")
      assert(putc.toSeq == Seq('H'.toInt), s"putc: $putc")
      assert(exit == 1, s"exit code $exit (1 means the second mtime read was larger)")
      val status = loads.find(_._1 == 0x100cL).map(_._2)
      assert(status.exists(s => (s & 1) == 1), s"UART STATUS: $status")
    }
  }

  it should "take the CLINT timer interrupt" in {
    val main = Seq(
      BigInt("000010b7", 16), // 0x1000: lui   x1, 0x1
      BigInt("10008093", 16), // 0x1004: addi  x1, x1, 0x100
      BigInt("30509073", 16), // 0x1008: csrw  mtvec, x1        handler at 0x1100
      BigInt("08000113", 16), // 0x100c: addi  x2, x0, 0x80
      BigInt("30411073", 16), // 0x1010: csrw  mie, x2          MTIE
      BigInt("020041b7", 16), // 0x1014: lui   x3, 0x2004       mtimecmp
      BigInt("0001a223", 16), // 0x1018: sw    x0, 4(x3)        high half 0
      BigInt("0c800213", 16), // 0x101c: addi  x4, x0, 200
      BigInt("0041a023", 16), // 0x1020: sw    x4, 0(x3)        low half 200
      BigInt("30046073", 16), // 0x1024: csrsi mstatus, 8       MIE
      BigInt("0000006f", 16)  // 0x1028: j     .
    )
    val handler = Seq(
      BigInt("100010b7", 16), // 0x1100: lui   x1, 0x10001      SimCtrl
      BigInt("00700113", 16), // 0x1104: addi  x2, x0, 7
      BigInt("0020a023", 16), // 0x1108: sw    x2, 0(x1)        EXIT 7
      BigInt("0000006f", 16)  // 0x110c: j     .
    )
    val prog = main ++ Seq.fill(0x40 - main.size)(nop) ++ handler ++ Seq.fill(8)(nop)

    simulate(new CoreSystem(c, Some(prog))) { dut =>
      dut.io.active.poke(true.B)
      dut.io.rxd.poke(true.B)
      dut.io.memInit.valid.poke(false.B)
      var exit = -1
      var cyc  = 0 // from reset: mtime counts from there
      while (!dut.io.ready.peek().litToBoolean) { dut.clock.step(); cyc += 1 } // the core sets its tables after reset
      while (exit < 0 && cyc < 1000 + 4096) {
        if (dut.io.exit.valid.peek().litToBoolean) exit = dut.io.exit.bits.peek().litValue.toInt
        dut.clock.step()
        cyc += 1
      }
      assert(exit == 7, s"no timer interrupt: exit $exit after $cyc cycles")
      assert(cyc > 200, s"exit after $cyc cycles, before mtime reached mtimecmp (200)")
    }
  }
}
