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

  for ((lines, full) <- Seq(1 -> false, 2 -> true))
    s"Fetch with $lines line(s) a cycle" should
      (if (full) "deliver 2 instructions from any start" else "stop at the end of a line, as RSD") in {
        implicit val c: CoreConfig = CoreConfig.RsdMatched.copy(resetPc = 0x100, fetchMaxLines = lines)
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
                // predicted jump from slot 0 or 1, often, and always before the end of the region
                val last  = pc >= base + size - 24
                val taken = if (last) 1 else r.nextInt(8)
                val to    = target()
                if (taken < 2) { dut.io.predTaken(0).poke((taken == 1).B); dut.io.predTaken(1).poke(true.B) }
                dut.io.predTarget.poke(to.U)
                val two    = dut.io.deq.bits(1).valid.peek().litToBoolean
                val offset = pc & 4
                dut.io.deq.bits(0).valid.expect(true.B)
                for (i <- 0 until (if (two) 2 else 1)) {
                  dut.io.deq.bits(i).bits.pc.expect((pc + 4 * i).U)
                  dut.io.deq.bits(i).bits.inst.expect(inst(pc + 4 * i).U)
                  dut.io.deq.bits(i).bits.fault.expect(false.B)
                }
                if (taken == 1) assert(!two, "a slot after a predicted jump")
                else if (offset == 0) assert(two, "both words of a line")
                else if (!full) assert(!two, "crossed a line")
                else if (warm) assert(two, f"one instruction from 0x$pc%x with both lines in the cache")
                if (two && offset != 0) crossed += 1
                if (ready) {
                  groups += 1
                  val n2 = if (two) 2 else 1
                  pc = if (taken == 1 || (taken == 0 && two)) to else pc + 4 * n2
                }
              }
              // a redirect now and then, in any cycle, also during a miss
              val redirect = r.nextInt(25) == 0
              dut.io.redirect.valid.poke(redirect.B)
              if (redirect) { pc = target(); dut.io.redirect.target.poke(pc.U) }
              dut.clock.step()
              dut.io.redirect.valid.poke(false.B)
            }
            assert((crossed > 0) == full)
          }
          run(1500, 0, 1 << 14, warm = false) // four times the cache: misses and evictions
          dut.io.redirect.valid.poke(true.B); pc = 0x400; dut.io.redirect.target.poke(pc.U); dut.clock.step()
          dut.io.redirect.valid.poke(false.B)
          run(1500, 0x400, 0x200, warm = false) // loads the region
          run(1500, 0x400, 0x200, warm = true)
        }
      }
}
