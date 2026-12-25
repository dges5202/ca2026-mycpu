// SPDX-License-Identifier: MIT
package ooo

import chisel3._
import chisel3.simulator.scalatest.ChiselSim
import ooo.config.CoreConfig
import ooo.exec.StageHit
import org.scalatest.flatspec.AnyFlatSpec

import scala.collection.mutable.ArrayBuffer
import scala.util.Random

/** Pipeline timing and recovery of the whole core (PROGRESS item 00, ADR-0006 to ADR-0008). */
/** The tests share one compiled core per data-memory latency (D-095): each `run` resets it and loads its program. */
class BackendPipeSpec extends AnyFlatSpec with ChiselSim with SharedSim[Core] {
  // Core timing without cache misses (idealCaches): these tests count cycles inside the core.
  implicit val c: CoreConfig = ooo.TestConfig.base.copy(idealCaches = true)

  protected def sharedModel(latency: Int) =
    new Core(c, memImage = Some((BigInt(0x1000), 8192)), dmemReadLatency = latency)

  // the model and the info lines of the body that runs now
  private var cur: Core                 = null
  private var curLat: Int               = 0
  private var curNote: ArrayBuffer[String] = null
  /** Registers `f` as the body of test `key`, on the model with data-memory latency `latency`. */
  private def body(key: String, latency: Int = 0)(f: => Unit): Unit =
    shared(key, latency) { (dut, note) => cur = dut; curLat = latency; curNote = note; f }
  private def note(s: String): Unit = curNote += s

  private object Asm {
    private def m(v: Int, hi: Int, lo: Int): Long = (v.toLong >> lo) & ((1L << (hi - lo + 1)) - 1)
    def r(f7: Int, rs2: Int, rs1: Int, f3: Int, rd: Int, op: Int = 0x33): BigInt =
      BigInt((f7.toLong << 25) | (rs2.toLong << 20) | (rs1.toLong << 15) | (f3.toLong << 12) | (rd.toLong << 7) | op)
    def i(imm: Int, rs1: Int, f3: Int, rd: Int, op: Int = 0x13): BigInt =
      BigInt((m(imm, 11, 0) << 20) | (rs1.toLong << 15) | (f3.toLong << 12) | (rd.toLong << 7) | op)
    def s(imm: Int, rs2: Int, rs1: Int, f3: Int): BigInt =
      BigInt((m(imm, 11, 5) << 25) | (rs2.toLong << 20) | (rs1.toLong << 15) | (f3.toLong << 12) | (m(imm, 4, 0) << 7) | 0x23)
    def b(off: Int, rs2: Int, rs1: Int, f3: Int): BigInt =
      BigInt(
        (m(off, 12, 12) << 31) | (m(off, 10, 5) << 25) | (rs2.toLong << 20) | (rs1.toLong << 15) | (f3.toLong << 12) |
          (m(off, 4, 1) << 8) | (m(off, 11, 11) << 7) | 0x63
      )
    def lui(rd: Int, imm20: Int): BigInt = BigInt((imm20.toLong << 12) | (rd.toLong << 7) | 0x37)
    def jal(off: Int, rd: Int): BigInt =
      BigInt(
        (m(off, 20, 20) << 31) | (m(off, 10, 1) << 21) | (m(off, 11, 11) << 20) | (m(off, 19, 12) << 12) |
          (rd.toLong << 7) | 0x6f
      )
    def jalr(imm: Int, rs1: Int, rd: Int): BigInt = i(imm, rs1, 0, rd, 0x67)
    val nop: BigInt = BigInt(0x13)
  }
  import Asm._

  private case class Commit(pc: Long, rd: Int, value: Long)

  /** Reference model: RV32IM with one CSR (`mscratch`), instructions at 0x1000, data memory separate. */
  private def reference(prog: Seq[BigInt], mem0: Seq[Int], memBase: Int): Seq[Commit] = {
    val mem = mem0.toArray
    val x   = Array.fill(32)(0)
    var mscratch = 0
    val out = ArrayBuffer.empty[Commit]
    var pc  = 0x1000
    def u(v: Int): Long = v.toLong & 0xffffffffL
    while ((pc - 0x1000) / 4 < prog.size) {
      val w   = prog((pc - 0x1000) / 4).toInt
      val op  = w & 0x7f
      val rd  = (w >> 7) & 31
      val f3  = (w >> 12) & 7
      val a   = x((w >> 15) & 31)
      val bv  = x((w >> 20) & 31)
      val f7  = w >>> 25
      val immI = w >> 20
      var next = pc + 4
      var wr: Option[Int] = None
      def alu(y: Int, sub: Boolean, sra: Boolean): Int = f3 match {
        case 0 => if (sub) a - y else a + y
        case 1 => a << (y & 31)
        case 2 => if (a < y) 1 else 0
        case 3 => if (u(a) < u(y)) 1 else 0
        case 4 => a ^ y
        case 5 => if (sra) a >> (y & 31) else a >>> (y & 31)
        case 6 => a | y
        case 7 => a & y
      }
      op match {
        case 0x37 => wr = Some(w & 0xfffff000)
        case 0x13 => wr = Some(alu(immI, sub = false, sra = (f7 & 0x20) != 0))
        case 0x33 if f7 == 1 =>
          val ovf = a == Int.MinValue && bv == -1
          wr = Some(f3 match {
            case 0 => a * bv
            case 1 => ((a.toLong * bv.toLong) >> 32).toInt
            case 2 => ((BigInt(a) * BigInt(u(bv))) >> 32).toInt
            case 3 => ((BigInt(u(a)) * BigInt(u(bv))) >> 32).toInt
            case 4 => if (bv == 0) -1 else if (ovf) a else a / bv
            case 5 => if (bv == 0) -1 else (u(a) / u(bv)).toInt
            case 6 => if (bv == 0) a else if (ovf) 0 else a % bv
            case 7 => if (bv == 0) a else (u(a) % u(bv)).toInt
          })
        case 0x73 =>
          require((w >>> 20) == 0x340, "the model only has mscratch")
          wr = Some(mscratch)
          val src = if (f3 >= 4) (w >> 15) & 31 else a
          mscratch = f3 & 3 match {
            case 1 => src
            case 2 => mscratch | src
            case 3 => mscratch & ~src
          }
        case 0x33 => wr = Some(alu(bv, sub = (f7 & 0x20) != 0, sra = (f7 & 0x20) != 0))
        case 0x03 =>
          val ad = a + immI - memBase
          def byte(k: Int): Int = mem(ad + k) & 0xff
          wr = Some(f3 match {
            case 0 => mem(ad).toByte.toInt
            case 1 => (byte(0) | (byte(1) << 8)).toShort.toInt
            case 2 => byte(0) | (byte(1) << 8) | (byte(2) << 16) | (byte(3) << 24)
            case 4 => byte(0)
            case 5 => byte(0) | (byte(1) << 8)
          })
        case 0x23 =>
          val ad = a + (((w >> 25) << 5) | rd) - memBase
          for (k <- 0 until (1 << f3)) mem(ad + k) = (bv >> (8 * k)) & 0xff
        case 0x6f =>
          val off = ((w >> 31) << 20) | (w & 0xff000) | (((w >> 20) & 1) << 11) | (((w >> 21) & 0x3ff) << 1)
          wr = Some(pc + 4)
          next = pc + off
        case 0x67 =>
          wr = Some(pc + 4)
          next = (a + immI) & ~1
        case 0x63 =>
          val off = ((w >> 31) << 12) | (((w >> 7) & 1) << 11) | (((w >> 25) & 0x3f) << 5) | (((w >> 8) & 0xf) << 1)
          val t = f3 match {
            case 0 => a == bv
            case 1 => a != bv
            case 4 => a < bv
            case 5 => a >= bv
            case 6 => u(a) < u(bv)
            case 7 => u(a) >= u(bv)
          }
          if (t) next = pc + off
      }
      val v = wr.filter(_ => rd != 0)
      v.foreach(x(rd) = _)
      out += Commit(pc.toLong, if (v.isDefined) rd else 0, v.map(u).getOrElse(0L))
      pc = next
    }
    out.toSeq
  }

  private case class Run(cycleOf: Map[Long, Int], issued: Set[Int], flushHits: BigInt, replays: BigInt, violations: BigInt, cycles: Int)

  /** Run `prog` at 0x1000 and compare every commit with the reference model. */
  private def run(prog: Seq[BigInt], mem: Seq[Int] = Seq.fill(0x200)(0), latency: Int = 0): Run = {
    val gold = reference(prog, mem, 0x1000)
    val pad  = Seq.fill(16 + prog.size % 2)(nop)
    var res: Run = null
    require(latency == curLat, s"run with latency $latency in a body on the model of latency $curLat")
    locally {
      val dut = cur
      SharedSim.loadCore(dut, 0x1000, prog ++ pad, 0x1000, mem)
      dut.io.hartId.poke(0.U)
      dut.io.active.poke(true.B)
      dut.io.redirect.valid.poke(false.B)
      dut.io.redirect.target.poke(0.U)
      dut.io.stall.poke(false.B)
      dut.io.msip.poke(false.B)
      dut.io.mtip.poke(false.B)
      dut.io.meip.poke(false.B)
      dut.io.recoveryStart.valid.poke(false.B)
      val cycleOf = scala.collection.mutable.Map.empty[Long, Int]
      val issued  = scala.collection.mutable.Set.empty[Int]
      var hits    = BigInt(0)
      var idx     = 0
      var cyc     = 0
      var last    = 0
      while (idx < gold.size && cyc - last < 400) {
        dut.clock.step()
        cyc += 1
        hits |= dut.io.flushHit.peek().litValue
        issued += dut.io.issued.peek().litValue.toInt
        for (i <- 0 until c.commitWidth if idx < gold.size) {
          val t = dut.io.commitTrace(i)
          if (t.valid.peek().litToBoolean) {
            val got = Commit(t.bits.pc.peek().litValue.toLong, t.bits.rd.peek().litValue.toInt, t.bits.rdVal.peek().litValue.toLong)
            assert(got == gold(idx), s"commit #$idx at cycle $cyc, latency $latency")
            cycleOf(got.pc) = cyc
            idx += 1
            last = cyc
          }
        }
      }
      assert(idx == gold.size, s"no commit for 400 cycles: $idx / ${gold.size} done at cycle $cyc, latency $latency")
      res = Run(
        cycleOf.toMap,
        issued.toSet,
        hits,
        dut.io.replayCountLoadMiss.peek().litValue,
        dut.io.violationCount.peek().litValue,
        cyc
      )
    }
    res
  }

  /** Commit distance between the first and last of `n` identical dependent instructions. */
  private def chainSpan(inst: BigInt, n: Int, mem: Seq[Int] = Seq.fill(0x200)(0)): Int = {
    // x1 = 0x1100 first; the chain starts at 0x1008.
    // The uops behind it read the final x1, so they fill the IQ without being ready: a ready one could
    // take the port a chain op needs (select goes by IQ entry, not by age).
    val tail = Seq.fill(24)(i(0, 1, 0, 0))
    val r = run(Seq(lui(1, 1), i(0x100, 1, 0, 1)) ++ Seq.fill(n)(inst) ++ tail, mem)
    assert(r.replays == 0, "no load missed, so nothing may replay")
    r.cycleOf(0x1008L + 4 * (n - 1)) - r.cycleOf(0x1008L)
  }

  "Back end" should "run a chain of dependent ALU ops at 1 per cycle (D-019)" in report("t1")
  body("t1") {
    assert(chainSpan(i(1, 1, 0, 1), 24) == 23) // addi x1,x1,1
  }

  it should "issue dependent multiplies 5 cycles apart (no bypass from complex, D-020)" in report("t2")
  body("t2") {
    assert(chainSpan(r(1, 1, 1, 0, 1), 8) == 7 * 5) // mul x1,x1,x1
  }

  it should "read the right operand at every producer-consumer distance" in report("t3")
  body("t3") {
    // For each producer class, a consumer 1 to 8 instructions behind it, with independent ops between
    // them, so the value comes from each bypass source and from the PRF. `run` checks the values.
    val producers = Seq(
      i(5, 2, 0, 3),          // addi x3,x2,5
      i(0, 16, 2, 3, 0x03),   // lw x3,0(x16)
      r(1, 2, 2, 0, 3),       // mul x3,x2,x2
      r(1, 2, 16, 5, 3)       // divu x3,x16,x2
    )
    val prog = ArrayBuffer[BigInt](lui(16, 1), i(0x100, 16, 0, 16), i(7, 0, 0, 2))
    for (pr <- producers; d <- 1 to 8) {
      prog += pr
      for (k <- 1 until d) prog += i(k, 2, 0, 8 + k)
      prog += r(0, 3, 3, 0, 4) // add x4,x3,x3
      prog += s(4, 4, 16, 2)   // sw x4,4(x16)
      prog += i(1, 2, 0, 2)    // change the producer's input
    }
    val res = run(prog.toSeq, rndMem)
    assert(res.cycles > 0)
  }

  it should "issue on all five lanes in one cycle when independent ops of every class are ready" in report("t4")
  body("t4") {
    // All ops wait for the divide, so they become ready together.
    val prog = Seq(lui(16, 1), i(0x100, 16, 0, 16), i(3, 0, 0, 2), i(1, 0, 0, 3)) ++ Seq(
      r(1, 3, 16, 5, 1),      // divu x1,x16,x3 (= x16)
      i(1, 1, 0, 4),          // addi
      i(2, 1, 0, 5),          // addi
      r(1, 2, 1, 0, 6),       // mul
      i(0, 1, 2, 7, 0x03),    // lw
      s(8, 2, 1, 2),          // sw, another address
      i(3, 1, 0, 8),
      i(4, 1, 0, 9)
    )
    val res = run(prog, rndMem)
    // the complex, load and store lanes and 2 int lanes (there may be more)
    def every(mask: Int): Boolean = (mask >> c.intIssueWidth) == 7 && Integer.bitCount(mask & ((1 << c.intIssueWidth) - 1)) >= 2
    assert(res.issued.exists(every(_)), s"lane masks seen: ${res.issued.toSeq.sorted.map(_.toBinaryString)}")
  }

  it should "lose 3 cycles per jal, which decode corrects (the predictor is untrained)" in report("t5")
  body("t5") {
    val prog = Seq.fill(8)(nop) ++ Seq.fill(12)(Seq(jal(8, 0), nop)).flatten
    val res  = run(prog)
    val at   = (0 until 12).map(k => res.cycleOf(0x1020L + 8 * k))
    assert(at.zip(at.tail).forall { case (a, b) => b - a == 4 }, at)
  }

  it should "take the penalty of the stage table for a mispredicted branch" in report("t6")
  body("t6") {
    // A taken branch, alone in its group. Recovery is 5 cycles after its select; from there
    // NP (same cycle), IF, PD, ID, RN, DS, SC: 11 cycles from select to select. The flushed IQ entries return
    // in 8 cycles and RN goes on 10 cycles after the recovery instead of 4 (D-088), which costs 6 more. Undoing
    // the renamed groups behind the branch is done by then. Without that wait (`iqRenameHold = false`, D-147)
    // RN goes on when the ROB walk of those groups ends, 4 more instead of 6 (measured on 2 and 3 lanes).
    // The branch commits one cycle later after its select than the target does, so commit to commit is one less.
    // Twelve nops keep the branch in slot 0 for widths 2, 3 and 4 without wrapping the 16-entry IQ free list onto
    // lane 0 twice when 16 % intIssueWidth != 0.
    val prog = Seq.fill(12)(nop) ++ Seq(b(8, 0, 0, 0), nop, nop, nop)
    val res  = run(prog)
    val d    = res.cycleOf(0x1038L) - res.cycleOf(0x1030L)
    note(s"branch to target, commit to commit: $d cycles")
    assert(d == 11 + (if (c.iqRenameHold) 6 else 4) - 1)
  }

  it should "learn a loop branch: BTB and PHT are trained from WB, as RSD" in report("t7")
  body("t7") {
    // x1 = 40; loop: addi x1, x1, -1; bne x1, x0, loop. Untrained, every taken bne mispredicts (about 16
    // cycles each). Once the BTB holds it, only the exit mispredicts.
    val prog = Seq.fill(8)(nop) ++ Seq(i(40, 0, 0, 1), i(-1, 1, 0, 1), b(-4, 0, 1, 1), nop, nop)
    val res  = run(prog)
    val d    = res.cycleOf(0x102cL) - res.cycleOf(0x1020L)
    note(s"40 iterations: $d cycles")
    assert(d < 200, s"the loop took $d cycles: the branch is not learned")
  }

  // Random programs: loads and stores to a few overlapping addresses, store addresses that depend on
  // loads, mul/div, and forward branches on loaded values (the predictor is untrained, so taken
  // branches mispredict).
  private def randomProgram(seed: Int, n: Int): Seq[BigInt] = {
    val g    = new Random(seed)
    val base = 16
    val ptr  = 17 // equals x16, but its producer chain depends on a load
    def reg  = 2 + g.nextInt(11)
    val out  = ArrayBuffer[BigInt](lui(base, 1), i(0x100, base, 0, base), i(0, base, 0, ptr))
    for (k <- 1 to 12) out += i(g.nextInt(4096) - 2048, 0, 0, k)
    var lastBranch = -100 // a branch must not jump into the middle of a call sequence
    def addrReg = if (g.nextInt(3) == 0) ptr else base
    while (out.size < n) {
      g.nextInt(23) match {
        case 0 | 1 | 2 | 3 | 4 =>
          val f3 = g.nextInt(8)
          out += r(if ((f3 == 0 || f3 == 5) && g.nextBoolean()) 0x20 else 0, reg, reg, f3, reg)
        case 5 | 6         => out += i(g.nextInt(4096) - 2048, reg, Seq(0, 2, 3, 4, 6, 7)(g.nextInt(6)), reg)
        case 7 | 8         => out += r(1, reg, reg, g.nextInt(4), reg)
        case 9             => out += r(1, reg, reg, 4 + g.nextInt(4), reg)
        case 10 | 11 | 12 | 13 =>
          val (f3, al) = Seq((0, 1), (1, 2), (2, 4), (2, 4), (4, 1), (5, 2))(g.nextInt(6))
          out += i(g.nextInt(16 / al) * al, addrReg, f3, reg, 0x03)
        case 14 | 15 | 16 =>
          val f3 = g.nextInt(3)
          out += s(g.nextInt(16 >> f3) << f3, reg, addrReg, f3)
        case 21 | 22 if out.size - lastBranch < 8 => out += nop
        case 21 => // call a function behind the return point, return, jump over it
          out += jal(8, 1)
          out += jal(12, 0)
          out += i(g.nextInt(64), reg, 0, reg)
          out += jalr(0, 1, 0)
        case 22 => out += jal(4 + 4 * g.nextInt(4), reg) // forward over ops that do not jump
          out ++= Seq.fill(3)(i(g.nextInt(64), reg, 0, reg))
        case 17 | 18 =>
          lastBranch = out.size
          out += b(8 + 4 * g.nextInt(6), reg, reg, Seq(0, 1, 4, 5, 6, 7)(g.nextInt(6)))
        case 19 => // ptr = base + (reg & 0), through a multiply
          val t = 18
          out += r(1, 0, reg, 0, t)
          out += r(0, t, base, 0, ptr)
        case 20 => // CSR on the load lane, while younger loads may run
          out += i(0x340, reg, Seq(1, 2, 3, 5, 6, 7)(g.nextInt(6)), reg, 0x73)
      }
    }
    out.toSeq ++ Seq.fill(8)(nop)
  }

  private val rnd = new Random(1)
  private val rndMem = Seq.fill(0x200)(rnd.nextInt(256))

  private val randomRuns = Seq((1, 0), (2, 0), (3, 1), (4, 2), (5, 3), (6, 7))
  private val randomRes  = scala.collection.mutable.Map.empty[Int, Run]
  for ((seed, lat) <- randomRuns) body(s"random-$seed", lat) {
    val res = run(randomProgram(seed, 700), rndMem, lat)
    note(s"seed $seed latency $lat: ${res.cycles} cycles, ${res.replays} replays, ${res.violations} violations")
    if (lat > 0) assert(res.replays > 0, s"latency $lat must cause replays")
    randomRes(seed) = res
  }

  it should "match the reference on random programs, with flushes in every stage and load-miss replays" in {
    for ((seed, _) <- randomRuns) report(s"random-$seed")
    val hits       = randomRes.values.map(_.flushHits).reduce(_ | _)
    val violations = randomRes.values.map(_.violations).sum
    val missing = Seq(
      "IS" -> StageHit.IS, "RR" -> StageHit.RR, "EX" -> StageHit.EX, "WB" -> StageHit.WB,
      "MT" -> StageHit.MT, "MA" -> StageHit.MA, "memWB" -> StageHit.MWB, "record" -> StageHit.REC,
      "IF" -> StageHit.IF, "PD" -> StageHit.PD, "ID" -> StageHit.ID, "RN" -> StageHit.RN, "DS" -> StageHit.DS
    ).collect { case (name, bit) if !hits.testBit(bit) => name }
    assert(missing.isEmpty, "stages never hit by a flush")
    assert(violations > 0, "no ordering violation was exercised")
  }
}
