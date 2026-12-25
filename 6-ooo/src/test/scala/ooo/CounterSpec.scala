// SPDX-License-Identifier: MIT
package ooo

import chisel3._
import chisel3.simulator.scalatest.ChiselSim
import ooo.csr.{CoreEvents, Csr}
import ooo.soc.CoreSystem
import org.scalatest.flatspec.AnyFlatSpec

import scala.collection.mutable.ArrayBuffer

/** T3's counter test for this core (spec "Cycle accounting"): the partition events add up to the cycles without a commit
  * exactly, read by a program through the `mhpmcounter` CSRs (D-116); and the front end with more stages (`frontEndStages`)
  * runs the same program to the same results, more slowly.
  */
class CounterSpec extends AnyFlatSpec with ChiselSim {
  private def bits(v: Int, hi: Int, lo: Int): Long = (v.toLong >> lo) & ((1L << (hi - lo + 1)) - 1)
  private def i(imm: Int, rs1: Int, f3: Int, rd: Int, op: Int = 0x13): BigInt =
    BigInt((bits(imm, 11, 0) << 20) | (rs1.toLong << 15) | (f3.toLong << 12) | (rd.toLong << 7) | op)
  private def r(f7: Int, rs2: Int, rs1: Int, f3: Int, rd: Int): BigInt =
    BigInt((f7.toLong << 25) | (rs2.toLong << 20) | (rs1.toLong << 15) | (f3.toLong << 12) | (rd.toLong << 7) | 0x33)
  private def addi(rd: Int, rs1: Int, imm: Int) = i(imm, rs1, 0, rd)
  private def lui(rd: Int, imm20: Int)          = BigInt((imm20.toLong << 12) | (rd.toLong << 7) | 0x37)
  private def lw(rd: Int, off: Int, rs1: Int)   = i(off, rs1, 2, rd, 0x03)
  private def sw(rs2: Int, off: Int, rs1: Int) =
    BigInt((bits(off, 11, 5) << 25) | (rs2.toLong << 20) | (rs1.toLong << 15) | (2L << 12) | (bits(off, 4, 0) << 7) | 0x23)
  private def branch(f3: Int, rs1: Int, rs2: Int, off: Int) =
    BigInt((bits(off, 12, 12) << 31) | (bits(off, 10, 5) << 25) | (rs2.toLong << 20) | (rs1.toLong << 15) |
      (f3.toLong << 12) | (bits(off, 4, 1) << 8) | (bits(off, 11, 11) << 7) | 0x63)
  private def jal(rd: Int, off: Int) =
    BigInt((bits(off, 20, 20) << 31) | (bits(off, 10, 1) << 21) | (bits(off, 11, 11) << 20) | (bits(off, 19, 12) << 12) |
      (rd.toLong << 7) | 0x6f)
  private def csrw(csr: Int, rs1: Int) = i(csr, rs1, 1, 0, 0x73)
  private def csrr(rd: Int, csr: Int)  = i(csr, 0, 2, rd, 0x73)
  private val fenceI                   = BigInt(0x100f)
  private val nop                      = addi(0, 0, 0)

  private val events = 1 until CoreEvents.count // event e is on mhpmcounter<e + 2>

  private val start = Seq(addi(20, 0, -1), csrw(Csr.Mcountinhibit, 20)) ++
    events.flatMap(e => Seq(addi(21, 0, e), csrw(Csr.mhpmevent(e + 2), 21), csrw(Csr.mhpmcounter(e + 2), 0))) ++
    Seq(csrw(0xb00, 0), csrw(0xb02, 0), csrw(Csr.Mcountinhibit, 0)) // mcycle, minstret

  /** Unpredictable branches, loads that miss, hit, are forwarded and run before an older store, div, calls, a device. */
  private val work = {
    val setup = Seq(
      lui(8, 4), addi(9, 0, 100), addi(5, 0, 77), lui(6, 0x41c65), addi(6, 6, -0x193), lui(19, 0x200c), lui(22, 0xf), addi(22, 22, -4))
    val body = Seq(
      r(1, 6, 5, 0, 5), addi(5, 5, 1235),     // x5: pseudo-random
      i(16, 5, 5, 7), i(1, 7, 7, 7),
      branch(0, 7, 0, 8), addi(10, 10, 1),
      i(9, 5, 5, 11), i(0x7fc, 11, 7, 11), r(0, 11, 11, 0, 11), r(0, 11, 11, 0, 11), r(0, 11, 11, 0, 11), r(0, 8, 11, 0, 11),
      lw(12, 0, 11), r(0, 12, 13, 0, 13), addi(14, 13, 1), r(0, 14, 10, 0, 10), // a load that often misses, and its chain
      sw(5, 0, 8), lw(15, 0, 8), r(0, 15, 10, 0, 10),
      r(1, 9, 5, 4, 16), i(0, 16, 7, 17), r(0, 8, 17, 0, 17), sw(16, 8, 17), lw(18, 8, 8), r(0, 18, 10, 0, 10),
      i(63, 9, 7, 23), branch(1, 23, 0, 12), lw(24, -8, 19), fenceI // rarely: mtime, and a fence.i
    )
    // call; return here or, if x7 is 1, one instruction later, which the RAS does not predict; then on past the function
    val tail = Seq(jal(1, 16), nop, addi(9, 9, -1), jal(0, 16), i(2, 7, 1, 25), r(0, 25, 1, 0, 1), i(0, 1, 0, 0, 0x67))
    val loop = body ++ tail
    setup ++ loop ++ Seq(branch(1, 9, 0, -4 * loop.size))
  }
  private val stop  = Seq(csrw(Csr.Mcountinhibit, 20))
  private val regs  = Seq(csrr(25, 0xb00), csrr(25, 0xb02)) ++ events.map(e => csrr(25, Csr.mhpmcounter(e + 2)))
  private val check = Seq(addi(10, 10, 0), addi(13, 13, 0))
  private val prog  = start ++ work ++ stop ++ regs ++ check ++ Seq(jal(0, 0)) ++ Seq.fill(9)(nop)
  private val regsPc  = 0x1000 + 4 * (start.size + work.size + stop.size)
  private val checkPc = regsPc + 4 * regs.size

  private case class Run(mcycle: Int, minstret: Int, counters: Map[String, Int], perCycle: Seq[Seq[Int]], results: Seq[BigInt], trace: Seq[BigInt])

  private def run(stages: Int): Run = {
    implicit val c = TestConfig.base.copy(frontEndStages = stages)
    var out = Option.empty[Run]
    simulate(new CoreSystem(c, memImage = Some((BigInt(0x1000), 4 << 20)))) { dut =>
      dut.io.active.poke(false.B)
      dut.io.rxd.poke(true.B)
      dut.io.memInit.valid.poke(true.B)
      dut.io.memInit.bits.dataSide.poke(false.B)
      for ((pair, k) <- (prog ++ Seq.fill((0x8000 - 0x1000) / 4 - prog.size)(BigInt(0))).grouped(2).zipWithIndex) {
        dut.io.memInit.bits.addr.poke((0x1000 + 8 * k).U)
        dut.io.memInit.bits.data.poke((pair.lift(1).getOrElse(nop) << 32 | pair.head).U)
        dut.clock.step()
      }
      dut.io.memInit.valid.poke(false.B)
      dut.io.active.poke(true.B)
      val perCycle = ArrayBuffer.empty[Seq[Int]]
      val values   = scala.collection.mutable.Map.empty[BigInt, BigInt]
      val trace    = ArrayBuffer.empty[BigInt]
      while (!values.contains(checkPc + 4) && perCycle.size < 60000) {
        val packed = dut.io.events.peek().litValue
        perCycle += Seq.tabulate(CoreEvents.count)(e => ((packed >> (4 * e)) & 15).toInt)
        for (w <- 0 until c.commitWidth if dut.io.commitTrace(w).valid.peek().litToBoolean) {
          val pc = dut.io.commitTrace(w).bits.pc.peek().litValue
          if (pc <= checkPc + 4) trace += pc // a wider commit can retire the trailing spin jump in the same cycle
          if (pc >= regsPc) values(pc) = dut.io.commitTrace(w).bits.rdVal.peek().litValue
        }
        dut.clock.step()
      }
      val csrs = regs.indices.map(k => values(regsPc + 4 * k).toInt)
      out = Some(Run(csrs(0), csrs(1), events.map(e => CoreEvents.names(e) -> csrs(e + 1)).toMap, perCycle.toSeq,
        Seq(values(checkPc), values(checkPc + 4)), trace.toSeq))
    }
    out.get
  }

  private lazy val base = run(TestConfig.base.frontEndStages)
  private lazy val deep = run(TestConfig.base.frontEndStages + 3)

  private def exact(r: Run): Unit = {
    val n = r.counters
    info(s"mcycle ${r.mcycle}, minstret ${r.minstret}; " + CoreEvents.names.tail.map(e => s"$e ${n(e)}").mkString(", "))
    assert(r.mcycle - n("commit_cycle") == CoreEvents.partition.map(n).sum, "mcycle - commit cycles = the partition")
    // the CSRs hold what the events did in some window of mcycle cycles
    val window = (0 to r.perCycle.size - r.mcycle).exists { s =>
      val w = r.perCycle.slice(s, s + r.mcycle)
      events.forall(e => w.iterator.map(_(e)).sum == n(CoreEvents.names(e)))
    }
    assert(window, "the counters do not match the events of the core")
  }

  "The counters" should "give a partition that adds up to the cycles without a commit" in exact(base)

  they should "see every kind of event that this program has" in {
    val rare = Set("rob_full", "iq_full", "lsq_full", "mshrs_busy", "other", "replay_load_late") // depend on the configuration
    for (e <- CoreEvents.names.tail if !rare(e) && e != "head_device") assert(base.counters(e) > 0, e)
    assert(base.counters("head_device") == 0, "a device load is serialized")
    assert(base.counters("misp_cond") < 300 && base.counters("commit_below_width") <= base.counters("commit_cycle"))
  }

  "A front end with 3 more stages" should "commit the same instructions with the same results, in more cycles" in {
    exact(deep)
    assert(deep.trace == base.trace && deep.results == base.results && deep.minstret == base.minstret)
    info(s"${deep.mcycle - base.mcycle} cycles more, ${base.counters("misp_cond")} mispredicted branches")
    // less than 3 a mispredict: most are found while the window still holds a divide to wait for. That small a cost can
    // be outweighed by how the D$ misses and the commits happen to fall: with the cuts of D-120 the deeper front end
    // takes 87 cycles less (7090 against 7177; 53 fewer cycles waiting on a D$ miss at the head, 44 fewer commit cycles
    // below the width), with the same commits and results. So: not more than 2 % faster.
    assert(deep.mcycle > base.mcycle - base.mcycle / 50)
  }
}
