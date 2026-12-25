// SPDX-License-Identifier: MIT
package ooo.frontend

import chisel3._
import chisel3.util._
import chisel3.simulator.scalatest.ChiselSim
import ooo.common.{FetchedInst, Redirect}
import ooo.config.CoreConfig
import org.scalatest.flatspec.AnyFlatSpec

/** `Fetch` on the real I$ and main memory. */
class FetchCacheHarness(image: Seq[Int])(implicit c: CoreConfig) extends Module {
  val io = IO(new Bundle {
    val active     = Input(Bool())
    val redirect   = Input(new Redirect)
    val predTaken  = Input(Vec(c.fetchWidth, Bool()))
    val predTarget = Input(UInt(32.W))
    val deq        = Decoupled(Vec(c.fetchWidth, Valid(new FetchedInst)))
  })
  val ic    = Module(new ICacheHarness(image))
  val fetch = Module(new Fetch)
  fetch.io.imem <> ic.io
  fetch.io.active     := io.active
  fetch.io.redirect   := io.redirect
  fetch.io.serialNext := false.B
  fetch.io.predTaken  := io.predTaken
  fetch.io.predTakenRaw := io.predTaken
  fetch.io.predTarget.foreach(_ := io.predTarget)
  io.deq <> fetch.io.deq
}

/** Fetch across lines (`fetchMaxLines`, D-109): the right instructions in order under misses, stalls, predicted jumps and
  * redirects, and a full group from any start once the lines are in the cache.
  */
class FetchCrossLineSpec extends AnyFlatSpec with ChiselSim {
  private val bytes = 1 << 14
  private def inst(addr: Int): BigInt = (BigInt(addr >> 2) << 7) | 0x13 // an OP-IMM, a different one at each address
  private val image = (0 until bytes by 4).flatMap(a => (0 until 4).map(b => ((inst(a) >> (8 * b)) & 0xff).toInt))

  for ((width, lines) <- Seq((2, 1), (2, 2), (4, 2)))
    s"Fetch, $width wide, with $lines line(s) a cycle" should
      (if (lines > 1) "fill the group from any start, as far as its lines reach" else "stop at the end of a line, as RSD") in {
        implicit val c: CoreConfig =
          CoreConfig.RsdMatched.copy(resetPc = 0x100, fetchMaxLines = lines, fetchWidth = width, renameWidth = width)
        simulate(new FetchCacheHarness(image)) { dut =>
          val r = new scala.util.Random(7)
          dut.io.active.poke(true.B)
          dut.io.redirect.valid.poke(false.B)
          dut.io.redirect.target.poke(0.U)
          dut.io.predTaken.foreach(_.poke(false.B))
          dut.io.predTarget.poke(0.U)

          /** `n` groups inside [base, base + size): checks every one; returns (groups, groups that filled both slots if allowed). */
          var pc = 0x100
          def run(n: Int, base: Int, size: Int, warm: Boolean): Unit = {
            def target() = base + 4 * r.nextInt(size / 4 - 8)
            var groups = 0; var cycles = 0; var crossed = 0
            while (groups < n) {
              cycles += 1
              assert(cycles < 40 * n + 1000, "fetch hangs")
              val ready = r.nextInt(4) != 0
              dut.io.deq.ready.poke(ready.B)
              dut.io.predTaken.foreach(_.poke(false.B))
              if (dut.io.deq.valid.peek().litToBoolean) {
                // predicted jump from a random slot, often, and always before the end of the region
                val taken = if (pc >= base + size - 24) 0 else r.nextInt(4 * width)
                val to    = target()
                for (i <- 0 until width) dut.io.predTaken(i).poke((i >= taken).B)
                dut.io.predTarget.poke(to.U)
                val got   = (0 until width).count(i => dut.io.deq.bits(i).valid.peek().litToBoolean)
                val first = 2 - (pc >> 2 & 1) // words up to the end of the first line
                val most  = Seq(width, first + 2 * (lines - 1), taken + 1).min
                for (i <- 0 until got) {
                  dut.io.deq.bits(i).valid.expect(true.B)
                  dut.io.deq.bits(i).bits.pc.expect((pc + 4 * i).U)
                  dut.io.deq.bits(i).bits.inst.expect(inst(pc + 4 * i).U)
                  dut.io.deq.bits(i).bits.fault.expect(false.B)
                }
                if (warm) assert(got == most, f"from 0x$pc%x with both lines in the cache")
                else assert(got == most || got == most.min(first), f"from 0x$pc%x")
                if (got > first) crossed += 1
                if (ready) {
                  groups += 1
                  pc = if (taken < got) to else pc + 4 * got
                }
              }
              // a redirect now and then, in any cycle, also during a miss
              val redirect = r.nextInt(25) == 0
              dut.io.redirect.valid.poke(redirect.B)
              if (redirect) { pc = target(); dut.io.redirect.target.poke(pc.U) }
              dut.clock.step()
              dut.io.redirect.valid.poke(false.B)
            }
            assert((crossed > 0) == (lines > 1))
          }
          run(1500, 0, 1 << 14, warm = false) // four times the cache: misses and evictions
          dut.io.redirect.valid.poke(true.B); pc = 0x400; dut.io.redirect.target.poke(pc.U); dut.clock.step()
          dut.io.redirect.valid.poke(false.B)
          run(1500, 0x400, 0x200, warm = false) // loads the region
          run(1500, 0x400, 0x200, warm = true)
          // a 2-byte-aligned redirect (as from DecodeRedirect on a misaligned jump or wrong-path data, D-145)
          dut.io.redirect.valid.poke(true.B); pc = 0x400; dut.io.redirect.target.poke(0x402.U); dut.clock.step()
          dut.io.redirect.valid.poke(false.B)
          run(16, 0x400, 0x200, warm = true)
        }
      }
}
