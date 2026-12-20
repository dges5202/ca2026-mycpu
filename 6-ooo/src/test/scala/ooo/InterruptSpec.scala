// SPDX-License-Identifier: MIT
package ooo

import chisel3._
import chisel3.simulator.scalatest.ChiselSim
import ooo.config.CoreConfig
import ooo.csr.Trap
import org.scalatest.flatspec.AnyFlatSpec

import scala.collection.mutable.ArrayBuffer

/** Interrupts, exceptions, `mepc` / `mtval` and `minstret` on the whole core (PROGRESS items 01 and 01b).
  *
  * A program is first run without interrupts. The same program is then run with timer interrupts that
  * arrive at many different cycles. Without the instructions of the interrupt handler, both runs must
  * give the same events, and each interrupt's `mepc` must be the pc of the next event.
  *
  * All tests run on one compiled core (D-095): each run resets it and loads its program.
  */
class InterruptSpec extends AnyFlatSpec with ChiselSim with SharedSim[Core] {
  implicit val c: CoreConfig = ooo.TestConfig.base

  private def m(v: Int, hi: Int, lo: Int): Long = (v.toLong >> lo) & ((1L << (hi - lo + 1)) - 1)
  private def i(imm: Int, rs1: Int, f3: Int, rd: Int, op: Int = 0x13): BigInt =
    BigInt((m(imm, 11, 0) << 20) | (rs1.toLong << 15) | (f3.toLong << 12) | (rd.toLong << 7) | op)
  private def addi(rd: Int, rs1: Int, imm: Int): BigInt = i(imm, rs1, 0, rd)
  private def r(f7: Int, rs2: Int, rs1: Int, f3: Int, rd: Int): BigInt =
    BigInt((f7.toLong << 25) | (rs2.toLong << 20) | (rs1.toLong << 15) | (f3.toLong << 12) | (rd.toLong << 7) | 0x33)
  private def lw(rd: Int, off: Int, rs1: Int): BigInt = i(off, rs1, 2, rd, 0x03)
  private def sw(rs2: Int, off: Int, rs1: Int): BigInt = BigInt(
    (m(off, 11, 5) << 25) | (rs2.toLong << 20) | (rs1.toLong << 15) | (2L << 12) | (m(off, 4, 0) << 7) | 0x23
  )
  private def b(f3: Int, rs1: Int, rs2: Int, off: Int): BigInt = BigInt(
    (m(off, 12, 12) << 31) | (m(off, 10, 5) << 25) | (rs2.toLong << 20) | (rs1.toLong << 15) | (f3.toLong << 12) |
      (m(off, 4, 1) << 8) | (m(off, 11, 11) << 7) | 0x63
  )
  private def lui(rd: Int, imm20: Int): BigInt = BigInt((imm20.toLong << 12) | (rd.toLong << 7) | 0x37)
  private def jal(rd: Int, off: Int): BigInt = BigInt(
    (m(off, 20, 20) << 31) | (m(off, 10, 1) << 21) | (m(off, 11, 11) << 20) | (m(off, 19, 12) << 12) |
      (rd.toLong << 7) | 0x6f
  )
  private def jalr(rd: Int, rs1: Int): BigInt             = i(0, rs1, 0, rd, 0x67)
  private def csrrw(rd: Int, csr: Int, rs1: Int): BigInt  = i(csr, rs1, 1, rd, 0x73)
  private def csrr(rd: Int, csr: Int): BigInt             = i(csr, 0, 2, rd, 0x73)
  private def csrrwi(rd: Int, csr: Int, u: Int): BigInt   = i(csr, u, 5, rd, 0x73)
  private def lh(rd: Int, off: Int, rs1: Int): BigInt = i(off, rs1, 1, rd, 0x03)
  private def lb(rd: Int, off: Int, rs1: Int): BigInt = i(off, rs1, 0, rd, 0x03)
  private def sh(rs2: Int, off: Int, rs1: Int): BigInt = BigInt(
    (m(off, 11, 5) << 25) | (rs2.toLong << 20) | (rs1.toLong << 15) | (1L << 12) | (m(off, 4, 0) << 7) | 0x23
  )
  private def auipc(rd: Int): BigInt                     = BigInt((rd.toLong << 7) | 0x17)
  private def jalrI(rd: Int, rs1: Int, imm: Int): BigInt = i(imm, rs1, 0, rd, 0x67)
  private val nop    = addi(0, 0, 0)
  private val ecall  = BigInt(0x73)
  private val ebreak = BigInt(0x100073)
  private val mret   = BigInt(0x30200073)
  private val wfi    = BigInt(0x10500073)
  private val (mstatus, mie, mtvec, mscratch, mepc, mcause, mtval) = (0x300, 0x304, 0x305, 0x340, 0x341, 0x342, 0x343)

  private val mainPc = 0x1080
  private val irqPc  = 0x1060 // 4 instructions: reads mepc, mcause, mtval into x30, x31, x29

  /** 0x1000: setup. 0x1020: vectored table. 0x1040: exception handler (skips the instruction). */
  private def image(main: Seq[BigInt]): Seq[BigInt] = {
    val setup = Seq(
      lui(1, 1),
      addi(2, 1, 0x100),
      addi(1, 1, 0x21), // table at 0x1020, vectored
      csrrw(0, mtvec, 1),
      addi(1, 0, 1 << Trap.Mti),
      csrrw(0, mie, 1),
      csrrwi(0, mstatus, 8),
      jal(0, mainPc - 0x101c)
    )
    val table = Seq(jal(0, 0x20)) ++ Seq.fill(6)(nop) ++ Seq(jal(0, irqPc - 0x103c))
    val exc   = Seq(csrr(28, mepc), csrr(27, mtval), csrr(26, mcause), addi(28, 28, 4), csrrw(0, mepc, 28), mret, nop, nop)
    val irq   = Seq(csrr(30, mepc), csrr(31, mcause), csrr(29, mtval), mret, nop, nop, nop, nop)
    val words = setup ++ table ++ exc ++ irq ++ main ++ Seq.fill(8)(nop)
    words ++ Seq.fill((4 - words.size % 4) % 4)(nop)
  }

  /** A retired instruction (`slot` = commit slot, not compared) or an exception. */
  private case class Ev(pc: Long, rd: Int, value: Long, trap: Boolean)(val slot: Int, val inst: Long)

  private def idle(dut: Core): Unit = {
    dut.io.hartId.poke(0.U)
    dut.io.active.poke(true.B)
    dut.io.redirect.valid.poke(false.B)
    dut.io.redirect.target.poke(0.U)
    dut.io.stall.poke(false.B)
    dut.io.msip.poke(false.B)
    dut.io.mtip.poke(false.B)
    dut.io.meip.poke(false.B)
    dut.io.recoveryStart.valid.poke(false.B)
  }

  /** Steps one cycle; returns the events of that cycle and the interrupt's `mepc`, if one is taken in it. */
  private def step(dut: Core): (Seq[Ev], Option[Long]) = {
    val out = observe(dut) // before the clock edge, so that it sees what was poked for this cycle
    dut.clock.step()
    out
  }

  private def observe(dut: Core): (Seq[Ev], Option[Long]) = {
    val commits = (0 until c.commitWidth).flatMap { s =>
      val t = dut.io.commitTrace(s)
      Option.when(t.valid.peek().litToBoolean) {
        Ev(
          t.bits.pc.peek().litValue.toLong,
          t.bits.rd.peek().litValue.toInt,
          t.bits.rdVal.peek().litValue.toLong,
          trap = false
        )(s, t.bits.inst.peek().litValue.toLong)
      }
    }
    val t = dut.io.trapTrace
    if (!t.valid.peek().litToBoolean) (commits, None)
    else {
      val pc = t.bits.pc.peek().litValue.toLong
      if (t.bits.interrupt.peek().litToBoolean) {
        assert(commits.isEmpty, "an instruction retired in the cycle of an interrupt")
        assert(t.bits.cause.peek().litValue == BigInt("80000007", 16))
        assert(t.bits.tval.peek().litValue == 0)
        assert(t.bits.nextPc.peek().litValue == 0x103c)
        (commits, Some(pc))
      } else (commits :+ Ev(pc, 0, t.bits.tval.peek().litValue.toLong, trap = true)(0, 0), None)
    }
  }

  /** One core for every test (D-095): main memory from 0x1000, which each run fills (`load`). */
  protected def sharedModel(variant: Int) = new Core(c, memImage = Some((BigInt(0x1000), 8192)))
  /** Resets the core and loads `image(main)`; the data at 0x1100 is 0. */
  private def load(dut: Core, main: Seq[BigInt]): Unit = {
    idle(dut)
    SharedSim.loadCore(dut, 0x1000, image(main))
  }
  private def baseline(dut: Core, main: Seq[BigInt], n: Int): Seq[Ev] = {
    val ev = ArrayBuffer.empty[Ev]
    load(dut, main)
    var cyc = 0
    while (ev.size < n && cyc < 40 * n) { ev ++= step(dut)._1; cyc += 1 }
    assert(ev.size >= n, s"only ${ev.size} events without interrupts")
    ev.toSeq
  }

  /** One interrupt after another, `gap` cycles after the previous handler's `mret`, for each gap in `gaps`.
    * With `drain`, fetch stops some cycles before the interrupt arrives, so that the ROB is empty then.
    * Returns, for each interrupt, the last events before it (newest first, in the slots in which they really
    * retired) and the event that it came before (in its slot without interrupts).
    */
  private def check(dut: Core, note: ArrayBuffer[String], main: Seq[BigInt], gaps: Seq[Int], n: Int = 1500,
      drain: Boolean = false, bound: Int = 300): Seq[(Seq[Ev], Ev)] = {
    val gold  = baseline(dut, main, n)
    val first = gold.indexWhere(_.pc >= mainPc)
    val seen  = ArrayBuffer.empty[(Seq[Ev], Ev)]
    var last  = Seq.empty[Ev]
    var worst = 0
    locally {
      load(dut, main)
      var idx = 0
      def plain(ev: Seq[Ev]): Unit = ev.foreach { e =>
        assert(e == gold(idx), s"event $idx after ${seen.size} interrupts, the last one before ${seen.lastOption.map(_._2)}")
        idx += 1
        last = (e +: last).take(3)
      }
      while (idx <= first) plain(step(dut)._1)
      for (gap <- gaps if idx < gold.size - 200) {
        for (_ <- 0 until gap) plain(step(dut)._1)
        if (drain) {
          dut.io.active.poke(false.B)
          for (_ <- 0 until 40) plain(step(dut)._1)
        }
        dut.io.mtip.poke(true.B)
        var epc  = Option.empty[Long]
        var wait = 0
        while (epc.isEmpty) {
          assert(wait < bound, s"interrupt not taken after $wait cycles, gap $gap, ${seen.size} interrupts before")
          val (ev, e) = step(dut)
          plain(ev)
          epc = e
          wait += 1
        }
        val (before, next) = (last.head, gold(idx))
        worst = worst.max(wait)
        assert(
          epc.get == next.pc,
          f"mepc 0x${epc.get}%x instead of 0x${next.pc}%x; last retired: 0x${before.inst}%08x at 0x${before.pc}%x, slot ${before.slot}"
        )
        seen += ((last, next))
        dut.io.active.poke(true.B)
        dut.io.mtip.poke(false.B)
        val handler = ArrayBuffer.empty[Ev]
        while (handler.size < 5) {
          val (ev, e) = step(dut)
          assert(e.isEmpty, "a second interrupt before the handler returned")
          val (h, p) = ev.splitAt(5 - handler.size)
          handler ++= h
          plain(p)
        }
        assert(
          handler.map(e => (e.pc, e.rd, e.value)).toSeq == Seq(
            (0x103cL, 0, 0L),
            (irqPc.toLong, 30, next.pc),
            (irqPc + 4L, 31, 0x80000007L),
            (irqPc + 8L, 29, 0L),
            (irqPc + 12L, 0, 0L)
          )
        )
      }
      val end = idx + 50
      while (idx < end) plain(step(dut)._1)
    }
    note += s"${seen.size} interrupts, taken at most $worst cycles after they arrive"
    assert(seen.size == gaps.size, "the program is too short for all gaps")
    seen.toSeq
  }

  private def isMret(e: Ev)   = !e.trap && e.inst == mret.toLong
  private def opcode(e: Ev)   = (e.inst & 0x7f).toInt
  private def taken(p: (Seq[Ev], Ev)) = p._2.pc != p._1.head.pc + 4

  "An interrupt" should "return to the instruction after both slots of a dual commit" in report("t1")
  shared("t1") { (dut, note) =>
    val seen = check(dut, note, Seq.tabulate(1000)(k => addi(5 + k % 4, 5 + k % 4, k % 100)), 0 until 8, n = 950, drain = true)
    assert(seen.count(_._1.head.slot == 1) > 3)
  }

  it should "return to the target of a taken branch" in report("t2")
  shared("t2") { (dut, note) =>
    // beq to the next line, again and again: cold predictor, so every one is mispredicted.
    val seen = check(dut, note, Seq(addi(5, 5, 1), b(0, 0, 0, 12), nop, nop, b(0, 0, 0, -16)), 0 until 40)
    assert(seen.exists(p => opcode(p._1.head) == 0x63 && taken(p)))
  }

  it should "return to the target of jal and jalr" in report("t3")
  shared("t3") { (dut, note) =>
    val seen = check(dut, note, Seq(jal(1, 12), addi(5, 5, 1), jal(0, -8), addi(6, 6, 1), jalr(0, 1)), 0 until 40)
    assert(seen.exists(p => opcode(p._1.head) == 0x6f) && seen.exists(p => opcode(p._1.head) == 0x67))
  }

  it should "return to the target of an mret" in report("t4")
  shared("t4") { (dut, note) =>
    val seen = check(dut, note, Seq(addi(5, 5, 1), ecall, jal(0, -8)), 0 until 60)
    // `mret` sets MIE at the end of the cycle in which it redirects fetch, so one group (the jal) still runs.
    assert(seen.exists(p => p._1.take(2).exists(isMret)))
  }

  it should "be taken in a bounded time in a loop that keeps the ROB busy" in report("t5")
  shared("t5") { (dut, note) =>
    // Dependent divides are slower than fetch, so without a hold the ROB never gets empty.
    val body = Seq(addi(6, 0, 3), addi(5, 0, -7)) ++ Seq.fill(4)(Seq(r(1, 6, 5, 4, 7), r(1, 6, 7, 6, 5))).flatten
    check(dut, note, body :+ jal(0, -4 * (body.size - 1)), (0 until 30).map(_ * 3), bound = 1500)
  }

  it should "be taken between two instructions that retire together without it" in report("t6")
  shared("t6") { (dut, note) =>
    // The divide is the second one of its fetch group and late, so it retires together with the first one of
    // the next group, and so on: the interrupt stops fetch between two groups, which is between the two slots.
    val body = Seq(addi(6, 0, 3), r(1, 6, 5, 5, 7)) ++ Seq.tabulate(12)(k => addi(8 + k % 4, 8 + k % 4, 1 + k))
    val seen = check(dut, note, body :+ jal(0, -4 * body.size), 0 until 40, n = 3000) // the loop jal is predicted once trained
    val n    = seen.count(_._2.slot == 1)
    note += s"$n of them between the two slots"
    // Was n > 3. Since the predictor tables are LUT RAM (M9), a reset no longer clears them, so every run after the first
    // starts with the loop predicted and the cases repeat: 3 of 40 (also with 80 arrival times).
    assert(n >= 3)
  }

  it should "be precise at any cycle of a mixed program" in report("t7")
  shared("t7") { (dut, note) =>
    val main = Seq(
      addi(5, 5, 1), //          0x1080
      addi(6, 6, 2),
      i(1, 5, 7, 7), //          andi x7,x5,1
      b(1, 7, 0, 8), //          bne x7,x0: taken every other time
      addi(6, 6, 3), //          0x1090
      jal(1, 0x34), //           0x1094 -> 0x10c8
      sw(6, 0, 2),
      lw(8, 0, 2),
      ecall, //                  0x10a0
      csrrw(9, mscratch, 6),
      r(1, 5, 6, 4, 11), //      div x11,x6,x5
      wfi,
      addi(12, 11, 1), //        0x10b0
      lw(13, 0, 2),
      r(0, 13, 12, 0, 14),
      ebreak,
      nop, //                    0x10c0
      jal(0, -0x44), //          0x10c4 -> 0x1080
      r(0, 6, 5, 0, 10), //      0x10c8
      r(1, 10, 10, 0, 10), //    mul
      jalr(0, 1) //              0x10d0
    )
    val seen = check(dut, note, main, (0 until 150).map(k => (k * 37) % 150 / 2), n = 5000)
    note += (s"distinct boundaries: ${seen.map(p => (p._1.head.pc, p._2.pc)).distinct.size}")
    assert(seen.count(p => p._2.trap) > 0, "no interrupt right before an ecall / ebreak")
  }

  "mtval" should "be the pc, the instruction word or 0, by the cause (T3-02)" in report("t8")
  shared("t8") { (dut, note) =>
    val badCsr = csrrw(0, 0x7c0, 5) // no such CSR
    val main = Seq(
      ecall, //       0x1080
      ebreak, //      0x1084
      badCsr, //      0x1088
      csrrwi(0, 0xc00, 1), // cycle is read-only
      lui(5, 0x80), // 0x1090
      jalr(0, 5) //   0x1094: nothing is mapped at 0x80000
    )
    val want = Seq(
      (0x1080L, 11L, 0L),
      (0x1084L, 3L, 0x1084L),
      (0x1088L, 2L, badCsr.toLong),
      (0x108cL, 2L, csrrwi(0, 0xc00, 1).toLong),
      (0x80000L, 1L, 0x80000L)
    )
    locally {
      load(dut, main)
      val traps = ArrayBuffer.empty[(Long, Long)]
      val regs  = Array.fill(32)(0L)
      val got   = ArrayBuffer.empty[(Long, Long, Long)]
      var cyc   = 0
      while (got.size < want.size && cyc < 1000) {
        val (ev, _) = step(dut)
        ev.foreach { e =>
          if (e.trap) traps += ((e.pc, e.value)) else regs(e.rd) = e.value
          if (e.pc == 0x1048) got += ((regs(28), regs(26), regs(27)))
        }
        cyc += 1
      }
      assert(got.toSeq == want, "(mepc, mcause, mtval) as the handler reads them")
      assert(traps.toSeq == want.map(w => (w._1, w._3)), "(pc, tval) in trapTrace")
    }
  }

  /** Runs `main` (with the exception handler, which skips the instruction) and returns, in order: the
    * exceptions as the handler reads them (mepc, mcause, mtval), the same from `trapTrace` (pc, cause,
    * tval), the retired pcs, and the last value written to each register.
    */
  private def runTraps(dut: Core, main: Seq[BigInt], until: Long): (Seq[(Long, Long, Long)], Seq[(Long, Long, Long)], Seq[Long], Array[Long]) = {
    val read  = ArrayBuffer.empty[(Long, Long, Long)]
    val trace = ArrayBuffer.empty[(Long, Long, Long)]
    val pcs   = ArrayBuffer.empty[Long]
    val regs  = Array.fill(32)(0L)
    locally {
      load(dut, main)
      var cyc = 0
      while (!pcs.contains(until) && cyc < 3000) {
        val tc = dut.io.trapTrace.bits.cause.peek().litValue.toLong
        val (ev, _) = step(dut)
        ev.foreach { e =>
          if (e.trap) trace += ((e.pc, tc, e.value))
          else {
            pcs += e.pc
            if (e.rd != 0) regs(e.rd) = e.value
            if (e.pc == 0x1048) read += ((regs(28), regs(26), regs(27)))
          }
        }
        cyc += 1
      }
      assert(pcs.contains(until), "the program did not reach its end")
    }
    (read.toSeq, trace.toSeq, pcs.toSeq, regs)
  }

  "An illegal instruction" should "trap with mtval = the word and not retire; every legal form retires (T3-02)" in report("t9")
  shared("t9") { (dut, note) =>
    val illegal = Seq(
      "ffffffff", // no opcode
      "00000000", // low bits not 11
      "202081b3", // add with funct7 0x10
      "40209093", // slli with funct7 0x20
      "02009093", // slli with bit 25 set
      "0000b083", // ld (funct3 3)
      "0000b023", // sd (funct3 3)
      "00002063", // branch funct3 2
      "00001067", // jalr funct3 1
      "0000200f", // fence funct3 2
      "10200073", // sret
      "30200173", // mret with rd = x2
      "34004073" // csr funct3 4
    ).map(BigInt(_, 16))
    val legal = Seq(
      "0000100f", // fence.i
      "0ff0000f", // fence iorw, iorw
      "4020d093", // srai
      "4020d0b3", // sra
      "0230c0b3" // div
    ).map(BigInt(_, 16))
    val main = illegal ++ legal :+ jal(0, 0)
    val end  = mainPc + 4L * (main.size - 1)
    val (read, trace, pcs, _) = runTraps(dut, main, end)
    val want = illegal.zipWithIndex.map { case (w, k) => (mainPc + 4L * k, 2L, w.toLong) }
    assert(read == want, "(mepc, mcause, mtval) as the handler reads them")
    assert(trace == want, "(pc, cause, tval) in trapTrace")
    for (k <- illegal.indices) assert(!pcs.contains(mainPc + 4L * k), f"illegal word at 0x${mainPc + 4 * k}%x retired")
    for (k <- legal.indices) {
      val pc = mainPc + 4L * (illegal.size + k)
      assert(pcs.contains(pc), f"legal word 0x${legal(k)}%08x at 0x$pc%x did not retire")
    }
  }

  "A misaligned load, store or jump" should "trap with mtval = the address or target, and change nothing (T3-02)" in report("t10")
  shared("t10") { (dut, note) =>
    // x2 = 0x1100 (setup); memory there is 0
    val main = Seq(
      addi(5, 0, 0x55), //   0x1080
      sw(5, 0, 2), //        0x1084  mem[0x1100] = 0x55
      lw(6, 2, 2), //        0x1088  misaligned, x6 stays 0
      lh(6, 1, 2), //        0x108c  misaligned
      lb(7, 1, 2), //        0x1090  fine: 0
      lh(8, 2, 2), //        0x1094  fine: 0
      sw(5, 1, 2), //        0x1098  misaligned, writes nothing
      sh(5, 3, 2), //        0x109c  misaligned
      lw(9, 0, 2), //        0x10a0  0x55: the misaligned stores wrote nothing
      auipc(11), //          0x10a4
      jalrI(12, 11, 10), //  0x10a8  target 0x10ae, x12 not written
      b(0, 0, 0, 6), //      0x10ac  beq taken to 0x10b2
      b(1, 0, 0, 6), //      0x10b0  bne not taken: retires
      jal(13, 2), //         0x10b4  target 0x10b6, x13 not written
      lw(10, 0, 2), //       0x10b8
      jal(0, 0) //           0x10bc
    )
    val (read, trace, pcs, regs) = runTraps(dut, main, 0x10bc)
    val want = Seq(
      (0x1088L, 4L, 0x1102L),
      (0x108cL, 4L, 0x1101L),
      (0x1098L, 6L, 0x1101L),
      (0x109cL, 6L, 0x1103L),
      (0x10a8L, 0L, 0x10aeL),
      (0x10acL, 0L, 0x10b2L),
      (0x10b4L, 0L, 0x10b6L)
    )
    assert(read == want, "(mepc, mcause, mtval) as the handler reads them")
    assert(trace == want, "(pc, cause, tval) in trapTrace")
    for ((pc, _, _) <- want) assert(!pcs.contains(pc), f"0x$pc%x retired")
    assert(Seq(0x1090L, 0x1094L, 0x10a0L, 0x10b0L, 0x10b8L).forall(pcs.contains))
    assert(regs(6) == 0 && regs(12) == 0 && regs(13) == 0, "a faulting instruction wrote its register")
    assert(regs(9) == 0x55 && regs(10) == 0x55, "a misaligned store changed memory")
  }

  "A CSR write to minstret" should "replace the count of the instruction that writes it (T3-04)" in report("t11")
  shared("t11") { (dut, note) =>
    val main = Seq(
      addi(14, 0, 100),
      csrrw(0, 0xb02, 14), // minstret = 100
      csrr(15, 0xb02), //     100
      nop, nop, nop, nop,
      csrr(16, 0xb02), //     100 + csrr + 4 nops = 105
      addi(14, 0, 7),
      csrrw(0, 0xb82, 14), // minstreth = 7
      csrr(17, 0xb82), //     7
      csrr(18, 0xb02), //     105 + csrr x16, addi, csrrw (not counted), csrr x17 = 108
      jal(0, 0)
    )
    val (_, _, _, regs) = runTraps(dut, main, mainPc + 4L * 12)
    assert((regs(15), regs(16), regs(17), regs(18)) == ((100L, 105L, 7L, 108L)))
  }

  "A CSR op, fence, mret or wfi" should "execute with no younger instruction executed past it (spec, D-090)" in report("t12")
  shared("t12") { (dut, note) =>
    // Each serialized op follows a long divide, so without serialization the younger addi runs ahead and
    // retires right after it. With it, the addi is renamed only after the serialized op has retired.
    val div = r(1, 6, 5, 4, 7) // div x7, x5, x6
    val main = Seq(
      addi(5, 0, 100),
      addi(6, 0, 3),
      div, csrrw(9, mscratch, 5), addi(10, 0, 1), //   0x1088 .. 0x1090
      div, i(0, 0, 0, 0, 0x0f), addi(11, 0, 2), //     fence at 0x1098
      div, wfi, addi(12, 0, 3), //                     wfi at 0x10a4
      div, csrrw(0, mepc, 0), nop, //                  mepc = 0 for the moment
      auipc(13), addi(13, 13, 16), csrrw(0, mepc, 13), // mepc = 0x10c4
      div, mret, //                                    mret at 0x10c0
      addi(14, 0, 4), //                               0x10c4, the mret target
      jal(0, 0) //                                     0x10c8
    )
    val cycleOf = scala.collection.mutable.Map.empty[Long, Int]
    locally {
      load(dut, main)
      var cyc = 0
      while (!cycleOf.contains(0x10c8) && cyc < 2000) {
        step(dut)._1.foreach(e => if (!e.trap) cycleOf.getOrElseUpdate(e.pc, cyc))
        cyc += 1
      }
    }
    for ((ser, next) <- Seq(0x108cL -> 0x1090L, 0x1098L -> 0x109cL, 0x10a4L -> 0x10a8L, 0x10c0L -> 0x10c4L)) {
      val gap = cycleOf(next) - cycleOf(ser)
      note += f"0x$ser%x to 0x$next%x: $gap cycles"
      assert(gap >= 6, f"the instruction after the serialized op at 0x$ser%x retired $gap cycles after it")
    }
  }
}
