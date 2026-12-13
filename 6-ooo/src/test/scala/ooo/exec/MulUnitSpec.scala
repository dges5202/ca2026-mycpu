// SPDX-License-Identifier: MIT
package ooo.exec

import chisel3._
import chisel3.simulator.scalatest.ChiselSim
import ooo.config.CoreConfig
import org.scalatest.flatspec.AnyFlatSpec

import scala.util.Random

class MulUnitSpec extends AnyFlatSpec with ChiselSim {
  implicit val c: CoreConfig = CoreConfig.RsdMatched
  private val M32 = (BigInt(1) << 32) - 1

  /** RV32M reference (Unprivileged spec, multiplication). op: 0=MUL 1=MULH 2=MULHSU 3=MULHU. */
  def ref(op: Int, a: Long, b: Long): Long = {
    val ua = BigInt(a & 0xffffffffL)
    val ub = BigInt(b & 0xffffffffL)
    val sa = if (ua >= (BigInt(1) << 31)) ua - (BigInt(1) << 32) else ua
    val sb = if (ub >= (BigInt(1) << 31)) ub - (BigInt(1) << 32) else ub
    val r = op match {
      case 0 => (sa * sb) & M32
      case 1 => ((sa * sb) >> 32) & M32
      case 2 => ((sa * ub) >> 32) & M32
      case _ => ((ua * ub) >> 32) & M32
    }
    r.toLong
  }

  private def idle(dut: MulUnit): Unit = {
    dut.io.in.valid.poke(false.B)
    dut.io.in.bits.robTag.poke(0.U)
    dut.io.in.bits.prd.poke(0.U)
    dut.io.in.bits.hasRd.poke(false.B)
    dut.io.in.bits.op.poke(0.U)
    dut.io.in.bits.a.poke(0.U)
    dut.io.in.bits.b.poke(0.U)
    dut.io.flushTag.valid.poke(false.B)
    dut.io.flushTag.bits.poke(0.U)
    dut.io.killTag.valid.poke(false.B)
    dut.io.killTag.bits.poke(0.U)
  }

  "MulUnit" should "match the RV32M reference for all four ops, pipelined 1/cycle, latency 3" in {
    val rnd   = new Random(12345)
    val edges = Seq(0L, 1L, 0xffffffffL, 0x80000000L, 0x7fffffffL, 0x80000001L, 2L, 0xfffffffeL)
    val vecs  = (edges.flatMap(a => edges.map(b => (a, b)))
      ++ Seq.fill(300)((rnd.nextInt().toLong & 0xffffffffL, rnd.nextInt().toLong & 0xffffffffL)))
      .flatMap { case (a, b) => (0 until 4).map(op => (op, a, b)) }
      .take(1400)

    simulate(new MulUnit) { dut =>
      idle(dut)
      dut.clock.step()
      var checked = 0
      val n = vecs.length
      for (k <- 0 until n + 2) {
        if (k < n) {
          val (op, a, b) = vecs(k)
          dut.io.in.valid.poke(true.B)
          dut.io.in.bits.robTag.poke(((k % 100) + 1).U)
          dut.io.in.bits.prd.poke(40.U)
          dut.io.in.bits.hasRd.poke(true.B)
          dut.io.in.bits.op.poke(op.U)
          dut.io.in.bits.a.poke(a.U)
          dut.io.in.bits.b.poke(b.U)
        } else {
          idle(dut)
        }
        dut.clock.step()
        if (k >= 2) {
          val (op, a, b) = vecs(k - 2)
          dut.io.out.valid.expect(true.B)
          dut.io.out.bits.robTag.expect(((k - 2) % 100 + 1).U)
          dut.io.out.bits.prd.expect(40.U)
          val got = dut.io.out.bits.data.peek().litValue.toLong
          val exp = ref(op, a, b)
          assert(got == exp, f"op=$op a=0x$a%08x b=0x$b%08x: got 0x$got%08x expected 0x$exp%08x (vec $k-2)")
          checked += 1
        }
      }
      assert(checked == n)
    }
  }

  it should "kill in-flight ops younger than flushTag and keep older ones" in {
    simulate(new MulUnit) { dut =>
      idle(dut)
      dut.clock.step()
      // Op A (robTag 5, 3*7) issued at cycle 0
      dut.io.in.valid.poke(true.B)
      dut.io.in.bits.robTag.poke(5.U)
      dut.io.in.bits.prd.poke(33.U)
      dut.io.in.bits.hasRd.poke(true.B)
      dut.io.in.bits.op.poke(0.U)
      dut.io.in.bits.a.poke(3.U)
      dut.io.in.bits.b.poke(7.U)
      dut.clock.step()
      // Op B (robTag 9, 2*2) issued at cycle 1; flush (tag 6) arrives the same cycle -> B is younger, killed
      dut.io.in.bits.robTag.poke(9.U)
      dut.io.in.bits.prd.poke(34.U)
      dut.io.in.bits.a.poke(2.U)
      dut.io.in.bits.b.poke(2.U)
      dut.io.flushTag.valid.poke(true.B)
      dut.io.flushTag.bits.poke(6.U)
      dut.clock.step()
      idle(dut)
      // Cycle 2 & 3: nothing else issued. A must come out at cycle 3 (2 steps after issue + 1).
      dut.io.out.valid.expect(false.B)
      dut.clock.step()
      dut.io.out.valid.expect(true.B)
      dut.io.out.bits.robTag.expect(5.U)
      dut.io.out.bits.data.expect(21.U)
      dut.clock.step()
      dut.io.out.valid.expect(false.B)
    }
  }
}
