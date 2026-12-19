// SPDX-License-Identifier: MIT
package ooo

import chisel3._
import chisel3.simulator.scalatest.ChiselSim
import ooo.config.CoreConfig
import org.scalatest.flatspec.AnyFlatSpec

import java.nio.file.{Files, Paths}
import scala.collection.mutable.ArrayBuffer
import scala.sys.process._

/** M3 gate: run riscv-tests (rv32ui, rv32um) on Core and compare every committed (pc, rd, rdVal)
  * 1-to-1 against Spike --log-commits (D-052, D-056). Each test also runs on RSD and must match
  * Spike there (D-051, scripts/rsd_cosim.py).
  */
class RiscvTestsCosimSpec extends AnyFlatSpec with ChiselSim {

  private val spikeBin = sys.env.getOrElse("SPIKE", s"${sys.props("user.home")}/.local/opt/spike/bin/spike")
  private val gccPref  = sys.env.getOrElse("GCC_PREFIX", "riscv64-unknown-elf-")

  private case class CompiledTest(
      startPc: Long,
      basePc: Long,
      words: Seq[BigInt],
      allBytes: Seq[Int],
      golden: Seq[(Long, Int, Long)]
  )

  private def compileAndRunSpike(name: String, suite: String = "rv32ui"): CompiledTest = {
    val outDir = Paths.get("build/riscv-tests-cosim")
    Files.createDirectories(outDir)
    val elfPath = outDir.resolve(s"$name.elf").toString
    val binPath = outDir.resolve(s"$name.bin").toString
    val logPath = outDir.resolve(s"$name.spike.log").toString
    val srcPath = s"verif/riscv-tests/$suite/$name.S"

    val gccCmd = Seq(
      s"${gccPref}gcc",
      "-march=rv32im_zicsr",
      "-mabi=ilp32",
      "-nostdlib",
      "-static",
      "-Wl,-e,_env_start",
      "-Wl,-Ttext-segment=0x80000000",
      "-o", elfPath,
      "verif/spike/env.S",
      srcPath
    )
    assert(gccCmd.! == 0, s"gcc failed for $name")

    // Find _start and base address of .text
    val nmOut = Seq(s"${gccPref}nm", elfPath).!!
    val envStartPc = nmOut.linesIterator
      .find(_.endsWith(" _env_start"))
      .map(l => java.lang.Long.parseUnsignedLong(l.trim.split("\\s+")(0), 16))
      .getOrElse(fail(s"_env_start not found in $elfPath"))

    val trapPc = nmOut.linesIterator
      .find(_.endsWith(" trap_handler"))
      .map(l => java.lang.Long.parseUnsignedLong(l.trim.split("\\s+")(0), 16))
      .getOrElse(fail(s"trap_handler not found in $elfPath"))

    val startPc = nmOut.linesIterator
      .find(_.endsWith(" _start"))
      .map(l => java.lang.Long.parseUnsignedLong(l.trim.split("\\s+")(0), 16))
      .getOrElse(fail(s"_start not found in $elfPath"))

    val objcopyCmd = Seq(s"${gccPref}objcopy", "-O", "binary", elfPath, binPath)
    assert(objcopyCmd.! == 0, s"objcopy failed for $name")
    val bytes    = Files.readAllBytes(Paths.get(binPath))
    val allBytes = bytes.map(_ & 0xff).toSeq
    val nWords   = (bytes.length + 3) / 4
    val words = (0 until nWords).map { i =>
      val b0 = if (4 * i < bytes.length) bytes(4 * i) & 0xff else 0
      val b1 = if (4 * i + 1 < bytes.length) bytes(4 * i + 1) & 0xff else 0
      val b2 = if (4 * i + 2 < bytes.length) bytes(4 * i + 2) & 0xff else 0
      val b3 = if (4 * i + 3 < bytes.length) bytes(4 * i + 3) & 0xff else 0
      BigInt(b0) | (BigInt(b1) << 8) | (BigInt(b2) << 16) | (BigInt(b3) << 24)
    }

    // Run Spike with --log-commits
    val spikeLog = new StringBuilder
    val spikeCmd = Seq(
      spikeBin,
      "--isa=rv32im_zifencei",
      "-m0x80000000:0x100000",
      "--log-commits",
      elfPath
    )
    val logger = ProcessLogger(_ => (), line => spikeLog.append(line).append('\n'))
    val rc = spikeCmd.!(logger)
    assert(rc == 0, s"Spike failed on $name (rc=$rc)")
    Files.writeString(Paths.get(logPath), spikeLog.toString())

    // Parse Spike commits from _start up to (not including) ecall (0x00000073)
    val lineRe = """^core\s+\d+:\s+\d+\s+0x([0-9a-fA-F]+)\s+\(0x([0-9a-fA-F]+)\)(.*)$""".r
    val rdRe   = """\bx(\d+)\s+0x([0-9a-fA-F]+)""".r
    val golden = ArrayBuffer.empty[(Long, Int, Long)]
    var started = false
    var done    = false
    for (line <- spikeLog.toString().linesIterator if !done) {
      line.trim match {
        case lineRe(pcHex, instHex, rest) =>
          val pc   = java.lang.Long.parseUnsignedLong(pcHex, 16)
          val inst = java.lang.Long.parseUnsignedLong(instHex, 16)
          if (!started && pc == startPc) started = true
          if (started) {
            if (pc == trapPc || inst == 0x00000073L) {
              done = true
            } else {
              val (rd, v) = rdRe.findFirstMatchIn(rest) match {
                case Some(m) =>
                  val r = m.group(1).toInt
                  if (r == 0) (0, 0L)
                  else (r, java.lang.Long.parseUnsignedLong(m.group(2), 16) & 0xffffffffL)
                case None => (0, 0L)
              }
              golden += ((pc, rd, v))
            }
          }
        case _ =>
      }
    }
    assert(golden.nonEmpty, s"Empty golden trace for $name")
    CompiledTest(startPc, envStartPc, words, allBytes, golden.toSeq)
  }

  /** Second golden leg (D-051): RSD must agree with Spike on the same test. Runs
    * scripts/rsd_cosim.py (RSD Verilator, full register file per commit). Fails if RSD cannot
    * run or disagrees; it is never skipped.
    */
  private def rsdAgreesWithSpike(name: String, suite: String): Unit = {
    val out = new StringBuilder
    val logger = ProcessLogger(l => out.append(l).append('\n'), l => out.append(l).append('\n'))
    val rc = Seq("python3", "scripts/rsd_cosim.py", "--name", name, "--suite", suite).!(logger)
    assert(rc == 0, s"[$name] RSD leg failed (rc=$rc):\n$out")
    info(s"$name: RSD matched Spike (PC + 32 registers per commit)")
  }

  private val Base     = BigInt("80000000", 16)
  private val MemBytes = 8192

  private val tests: Seq[(String, String)] =
    Seq("add", "addi", "beq", "lw", "sw", "ld_st", "st_ld", "simple", "lui", "auipc", "and", "andi", "or", "ori",
      "xor", "xori", "sub", "slt", "slti", "sltiu", "sltu", "sll", "slli", "srl", "srli", "sra", "srai", "bne", "blt",
      "bge", "bltu", "bgeu", "jal", "jalr", "lb", "lbu", "lh", "lhu", "sb", "sh").map(_ -> "rv32ui") ++
      Seq("mul", "mulh", "mulhsu", "mulhu", "div", "divu", "rem", "remu").map(_ -> "rv32um") ++
      Seq("fence_i").map(_ -> "own") // verif/riscv-tests/own: this project's tests

  /** `COSIM_ONLY=add,lw` runs only those tests. */
  private val only: Option[Set[String]] = sys.env.get("COSIM_ONLY").map(_.split(",").map(_.trim).toSet)

  /** `COSIM_CONFIG=Tage` runs them on that configuration (`CoreConfig.named`). */
  private val cfg: CoreConfig = CoreConfig.named(sys.env.getOrElse("COSIM_CONFIG", "RsdMatched"))

  /** Runs the tests on one Core model (D-094): reset, write the program into main memory, run from `_env_start`
    * (as Spike and RSD), and compare every commit from `_start` with Spike. A mismatch or a time-out
    * is collected, and the next test runs. Returns the failures.
    * `t2Div`: with T2's divider (`divEarlyOut = false`, D-081); the result line is not the "1-to-1 in" one that
    * the cycle totals are taken from.
    */
  private def runCoreCosims(sel: Seq[(String, String, CompiledTest)], t2Div: Boolean): Seq[String] = {
    // The core starts at Base, where the loader puts `j _env_start` (`_env_start` is the first byte of the
    // image, after the ELF headers, and moves a little from test to test). The jump commits before `_start`.
    implicit val c: CoreConfig = cfg.copy(resetPc = Base, divEarlyOut = !t2Div)
    def jal0(off: Long): BigInt = {
      val i = off & 0x1fffff
      BigInt((((i >> 20) & 1) << 31) | (((i >> 1) & 0x3ff) << 21) | (((i >> 11) & 1) << 20) | (((i >> 12) & 0xff) << 12) | 0x6f)
    }
    val fails = ArrayBuffer.empty[String]
    if (sel.nonEmpty) simulate(new Core(c, memImage = Some((Base, MemBytes)))) { dut =>
      dut.io.hartId.poke(0.U)
      dut.io.redirect.valid.poke(false.B)
      dut.io.redirect.target.poke(0.U)
      dut.io.stall.poke(false.B)
      dut.io.msip.poke(false.B)
      dut.io.mtip.poke(false.B)
      dut.io.meip.poke(false.B)
      dut.io.time.poke(0.U)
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

      for ((name, _, t) <- sel) {
        val off = (t.basePc - Base).toInt
        assert(off >= 8 && off + t.allBytes.length <= MemBytes, s"[$name] image must start after the jump and fit")
        // reset, then write the image 8 bytes a cycle while the core is not active
        dut.io.active.poke(false.B)
        dut.io.memInit.valid.poke(false.B)
        dut.io.memInit.bits.dataSide.poke(false.B)
        dut.reset.poke(true.B)
        dut.clock.step()
        dut.reset.poke(false.B)
        for (e <- off / 8 until (off + t.allBytes.length + 7) / 8) {
          val v = (0 until 8).map(b => BigInt(t.allBytes.lift(8 * e + b - off).getOrElse(0)) << (8 * b)).sum
          dut.io.memInit.valid.poke(true.B)
          dut.io.memInit.bits.addr.poke((Base + 8 * e).U)
          dut.io.memInit.bits.data.poke(v.U)
          dut.clock.step()
        }
        dut.io.memInit.valid.poke(true.B)
        dut.io.memInit.bits.addr.poke(Base.U)
        dut.io.memInit.bits.data.poke((BigInt(0x00000013) << 32 | jal0(off)).U)
        dut.clock.step()
        dut.io.memInit.valid.poke(false.B)
        dut.io.active.poke(true.B)

        val maxCycles = t.golden.size * 12 + 400 + 4000 // + 4000: a fence.i flushes the caches first
        var idx       = 0
        var cyc       = 0
        var started   = false // commits before `_start` are the environment's (not in the Spike trace)
        var err: Option[String] = None
        while (err.isEmpty && idx < t.golden.size && cyc < maxCycles) {
          dut.clock.step()
          cyc += 1
          for (i <- 0 until c.commitWidth if err.isEmpty && idx < t.golden.size) {
            if (dut.io.commitTrace(i).valid.peek().litToBoolean) {
              val pc    = dut.io.commitTrace(i).bits.pc.peek().litValue.toLong & 0xffffffffL
              started ||= pc == t.startPc
              if (started) {
                val rd    = dut.io.commitTrace(i).bits.rd.peek().litValue.toInt
                val rdVal = dut.io.commitTrace(i).bits.rdVal.peek().litValue.toLong & 0xffffffffL
                val (gPc, gRd, gVal) = t.golden(idx)
                if ((pc, rd, rdVal) != (gPc, gRd, gVal))
                  err = Some(
                    f"[$name] MISMATCH at commit #$idx (cycle $cyc): " +
                      f"DUT=(pc=0x$pc%08x, x$rd=0x$rdVal%08x) vs Spike=(pc=0x$gPc%08x, x$gRd=0x$gVal%08x)"
                  )
                idx += 1
              }
            }
          }
        }
        if (err.isEmpty && idx < t.golden.size) err = Some(s"[$name] Timed out at commit $idx / ${t.golden.size} after $cyc cycles")
        err match {
          case Some(e) => fails += e; info(e)
          case None =>
            if (t2Div) info(f"$name with T2's divider: ${t.golden.size} commits matched Spike, $cyc cycles")
            else info(f"$name: ${t.golden.size} commits matched Spike 1-to-1 in $cyc cycles (IPC=${t.golden.size.toDouble / cyc}%.2f)")
        }
      }
    }
    fails.toSeq
  }

  "Core co-sim against Spike" should "pass every rv32ui and rv32um test 1-to-1, on one model (D-094), and RSD too" in {
    val sel   = tests.filter(t => only.forall(_(t._1))).map { case (n, s) => (n, s, compileAndRunSpike(n, s)) }
    val fails = runCoreCosims(sel, t2Div = false)
    // second golden leg: RSD on the same tests, four at a time
    import scala.concurrent.{Await, Future}
    import scala.concurrent.duration.Duration
    import scala.concurrent.ExecutionContext.Implicits.global
    val rsd = sel.grouped(4).flatMap { g =>
      Await.result(Future.sequence(g.map { case (n, s, _) => Future(scala.util.Try(rsdAgreesWithSpike(n, s))) }), Duration.Inf)
        .collect { case scala.util.Failure(e) => e.getMessage }
    }.toSeq
    assert(fails.isEmpty && rsd.isEmpty, (fails ++ rsd).mkString("\n"))
  }

  it should "pass rv32um div, divu, rem, remu 1-to-1 with T2's divider (D-081)" in {
    val sel = Seq("div", "divu", "rem", "remu").filter(n => only.forall(_(n))).map(n => (n, "rv32um", compileAndRunSpike(n, "rv32um")))
    val fails = runCoreCosims(sel, t2Div = true)
    assert(fails.isEmpty, fails.mkString("\n"))
  }
}
