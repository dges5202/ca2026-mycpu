// SPDX-License-Identifier: MIT
package ooo.exec

import chisel3._
import chisel3.simulator.scalatest.ChiselSim
import ooo.config.CoreConfig
import org.scalatest.flatspec.AnyFlatSpec

import scala.util.Random

class DividerSpec extends AnyFlatSpec with ChiselSim {
  implicit val c: CoreConfig = CoreConfig.RsdMatched
  private val TWO32 = BigInt(1) << 32

  /** RV32M reference for div/divu/rem/remu (Unprivileged spec). op: 0=DIV 1=DIVU 2=REM 3=REMU. */
  def ref(op: Int, a: Long, b: Long): Long = {
    val ua = BigInt(a & 0xffffffffL)
    val ub = BigInt(b & 0xffffffffL)
    def sgn(u: BigInt): BigInt = if (u >= (TWO32 >> 1)) u - TWO32 else u
    val signed = op == 0 || op == 2
    val x = if (signed) sgn(ua) else ua
    val y = if (signed) sgn(ub) else ub
    val r: BigInt =
      if (y == 0) {
        if (op == 0 || op == 1) BigInt(-1) else x
      } else if (signed && x == -(TWO32 >> 1) && y == -1) {
        if (op == 0) x else BigInt(0)
      } else if (op == 0 || op == 1) x / y
      else x % y // Scala BigInt `%` takes the sign of the dividend, as RISC-V rem does
    (r & (TWO32 - 1)).toLong
  }

  /** Expected latency from fire to response (RSD QuickDivider, D-096): n + 2, n = significant bits of the 33-bit dividend. */
  def expLatency(op: Int, a: Long, b: Long): Int = {
    val signed = op == 0 || op == 2
    val ua     = BigInt(a & 0xffffffffL)
    val z      = if (signed && ua >= (TWO32 >> 1)) ua - TWO32 else ua // value of the 33-bit dividend
    // all bits equal the sign bit: 0 or -1 -> 1; else bit length of the magnitude-like form + 1
    val n = if (z == 0 || z == -1) 1 else (if (z > 0) z.bitLength else (-z - 1).bitLength) + 1
    n + 2
  }

  private def idle(dut: DivUnit): Unit = {
    dut.io.req.valid.poke(false.B)
    dut.io.req.bits.robTag.poke(0.U)
    dut.io.req.bits.prd.poke(0.U)
    dut.io.req.bits.hasRd.poke(false.B)
    dut.io.req.bits.op.poke(0.U)
    dut.io.req.bits.a.poke(0.U)
    dut.io.req.bits.b.poke(0.U)
    dut.io.flushTag.valid.poke(false.B)
    dut.io.flushTag.bits.poke(0.U)
  }

  private def issue(dut: DivUnit, tag: Int, op: Int, a: Long, b: Long): Unit = {
    dut.io.req.valid.poke(true.B)
    dut.io.req.bits.robTag.poke(tag.U)
    dut.io.req.bits.prd.poke(42.U)
    dut.io.req.bits.hasRd.poke(true.B)
    dut.io.req.bits.op.poke(op.U)
    dut.io.req.bits.a.poke(a.U)
    dut.io.req.bits.b.poke(b.U)
    dut.clock.step() // fire
    dut.io.req.valid.poke(false.B)
  }

  /** Waits for the response; returns (data, cycles from fire). */
  private def await(dut: DivUnit): (Long, Int) = {
    var cyc = 1 // the fire step put the divider in Setup, which is cycle 1
    while (!dut.io.resp.valid.peek().litToBoolean) {
      dut.clock.step()
      cyc += 1
      assert(cyc <= 40, "divider did not respond")
    }
    val v = dut.io.resp.bits.data.peek().litValue.toLong
    dut.clock.step()
    (v, cyc)
  }

  /** T2's divider: 1 cycle for the special cases, otherwise 34. */
  def iterLatency(op: Int, a: Long, b: Long): Int = {
    val signed = op == 0 || op == 2
    val ua = BigInt(a & 0xffffffffL)
    val ub = BigInt(b & 0xffffffffL)
    if (ub == 0 || (signed && ua == (TWO32 >> 1) && ub == TWO32 - 1)) 1 else 34
  }

  // The same reference tests for both dividers (D-081).
  for (
    (name, gen, expLat) <- Seq[(String, () => DivUnit, (Int, Long, Long) => Int)](
      ("Divider (RSD QuickDivider)", () => new Divider, expLatency),
      ("IterDivider (T2)", () => new IterDivider, iterLatency)
    )
  ) {

  name should "match the RV32M reference for div/divu/rem/remu with the expected latency" in {
    val rnd   = new Random(777)
    val edges = Seq(0L, 1L, 2L, 3L, 7L, 0xffffffffL, 0x80000000L, 0x7fffffffL, 0x80000001L, 0xfffffffeL,
      0x10000L, 0xdeadbeefL, 0x12345678L)
    val pairs = edges.flatMap(a => edges.map(b => (a, b))) ++
      Seq.fill(400)((rnd.nextInt().toLong & 0xffffffffL, rnd.nextInt().toLong & 0xffffffffL)) ++
      Seq.fill(200) {
        val sh = rnd.nextInt(32)
        (rnd.nextInt().toLong & 0xffffffffL, (rnd.nextInt().toLong & 0xffffffffL) >>> sh)
      }
    simulate(gen()) { dut =>
      idle(dut)
      dut.clock.step()
      var checked = 0
      for ((a, b) <- pairs; op <- 0 until 4) {
        dut.io.req.ready.expect(true.B)
        issue(dut, 5, op, a, b)
        val (got, lat) = await(dut)
        val exp = ref(op, a, b)
        assert(got == exp, f"op=$op a=0x$a%08x b=0x$b%08x: got 0x$got%08x expected 0x$exp%08x")
        assert(lat == expLat(op, a, b), s"op=$op a=$a b=$b: latency $lat expected ${expLat(op, a, b)}")
        checked += 1
      }
      assert(checked == pairs.length * 4)
    }
  }

  it should "abandon the request in progress on a flush that kills it, and accept the next one" in {
    simulate(gen()) { dut =>
      idle(dut)
      dut.clock.step()
      // Long divide (0xffffffff / 1 => 31 iterations) with tag 9
      issue(dut, 9, 1, 0xffffffffL, 1L)
      dut.io.req.ready.expect(false.B)
      // Flush tag 6 kills tag 9 (younger)
      dut.io.flushTag.valid.poke(true.B)
      dut.io.flushTag.bits.poke(6.U)
      dut.clock.step()
      dut.io.flushTag.valid.poke(false.B)
      dut.io.resp.valid.expect(false.B)
      dut.io.req.ready.expect(true.B)
      // Divider is idle again and serves a new request
      issue(dut, 11, 0, 100L, 7L)
      val (got, _) = await(dut)
      assert(got == 14L)
    }
  }

  it should "keep an older request on a flush that only kills younger ones" in {
    simulate(gen()) { dut =>
      idle(dut)
      dut.clock.step()
      issue(dut, 3, 3, 100L, 7L) // remu tag 3 => 2
      dut.io.flushTag.valid.poke(true.B)
      dut.io.flushTag.bits.poke(8.U) // 3 is older than 8: survives
      dut.clock.step()
      dut.io.flushTag.valid.poke(false.B)
      val (got, _) = await(dut)
      assert(got == 2L)
    }
  }
  }
}
