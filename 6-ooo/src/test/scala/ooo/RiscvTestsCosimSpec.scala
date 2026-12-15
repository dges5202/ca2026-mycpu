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
      "--isa=rv32im",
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

  /** `t2Div`: with T2's divider (`divEarlyOut = false`, D-081); no RSD leg, and the result line is not
    * the "1-to-1 in" one that the cycle totals are taken from.
    */
  private def runCoreCosim(name: String, suite: String = "rv32ui", t2Div: Boolean = false): Unit = {
    val t = compileAndRunSpike(name, suite)
    implicit val c: CoreConfig = CoreConfig.RsdMatched.copy(resetPc = BigInt(t.startPc), divEarlyOut = !t2Div)
    val lineBytes   = c.icacheLineBytes
    val alignedBase = BigInt(t.basePc) & ~BigInt(lineBytes - 1)
    val leadZeros   = ((BigInt(t.basePc) - alignedBase) / 4).toInt
    val rawWords    = Seq.fill(leadZeros)(BigInt(0)) ++ t.words
    val wpl         = c.wordsPerLine
    val tailPad     = (wpl - (rawWords.length % wpl)) % wpl + wpl
    val paddedWords = rawWords ++ Seq.fill(tailPad)(BigInt(0x00000013))

    simulate(new Core(c, Some(paddedWords), Some(alignedBase), Some((BigInt(t.basePc), t.allBytes)))) { dut =>
      dut.io.hartId.poke(0.U)
      dut.io.active.poke(true.B)
      dut.io.redirect.valid.poke(false.B)
      dut.io.redirect.target.poke(0.U)
      dut.io.stall.poke(false.B)
      dut.io.msip.poke(false.B)
      dut.io.mtip.poke(false.B)
      dut.io.meip.poke(false.B)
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

      val maxCycles = t.golden.size * 12 + 200
      var idx       = 0
      var cyc       = 0
      while (idx < t.golden.size && cyc < maxCycles) {
        dut.clock.step()
        cyc += 1
        for (i <- 0 until c.commitWidth if idx < t.golden.size) {
          if (dut.io.commitTrace(i).valid.peek().litToBoolean) {
            val pc    = dut.io.commitTrace(i).bits.pc.peek().litValue.toLong & 0xffffffffL
            val rd    = dut.io.commitTrace(i).bits.rd.peek().litValue.toInt
            val rdVal = dut.io.commitTrace(i).bits.rdVal.peek().litValue.toLong & 0xffffffffL
            val (gPc, gRd, gVal) = t.golden(idx)
            assert(
              (pc, rd, rdVal) == (gPc, gRd, gVal),
              f"[$name] MISMATCH at commit #$idx (cycle $cyc): " +
                f"DUT=(pc=0x$pc%08x, x$rd=0x$rdVal%08x) vs Spike=(pc=0x$gPc%08x, x$gRd=0x$gVal%08x)"
            )
            idx += 1
          }
        }
      }
      assert(
        idx == t.golden.size,
        s"[$name] Timed out at commit $idx / ${t.golden.size} after $cyc cycles"
      )
      if (t2Div) info(f"$name with T2's divider: ${t.golden.size} commits matched Spike, $cyc cycles")
      else info(f"$name: ${t.golden.size} commits matched Spike 1-to-1 in $cyc cycles (IPC=${t.golden.size.toDouble / cyc}%.2f)")
    }
    if (!t2Div) rsdAgreesWithSpike(name, suite)
  }

  "Core co-sim against Spike" should "pass rv32ui/add 1-to-1" in {
    runCoreCosim("add")
  }

  it should "pass rv32ui/addi 1-to-1" in {
    runCoreCosim("addi")
  }

  it should "pass rv32ui/beq 1-to-1" in {
    runCoreCosim("beq")
  }

  it should "pass rv32ui/lw 1-to-1" in {
    runCoreCosim("lw")
  }

  it should "pass rv32ui/sw 1-to-1" in {
    runCoreCosim("sw")
  }

  it should "pass rv32ui/ld_st 1-to-1" in {
    runCoreCosim("ld_st")
  }

  it should "pass rv32ui/st_ld 1-to-1" in {
    runCoreCosim("st_ld")
  }

  it should "pass rv32ui/simple 1-to-1" in {
    runCoreCosim("simple")
  }

  it should "pass rv32ui/lui 1-to-1" in {
    runCoreCosim("lui")
  }

  it should "pass rv32ui/auipc 1-to-1" in {
    runCoreCosim("auipc")
  }

  it should "pass rv32ui/and 1-to-1" in {
    runCoreCosim("and")
  }

  it should "pass rv32ui/andi 1-to-1" in {
    runCoreCosim("andi")
  }

  it should "pass rv32ui/or 1-to-1" in {
    runCoreCosim("or")
  }

  it should "pass rv32ui/ori 1-to-1" in {
    runCoreCosim("ori")
  }

  it should "pass rv32ui/xor 1-to-1" in {
    runCoreCosim("xor")
  }

  it should "pass rv32ui/xori 1-to-1" in {
    runCoreCosim("xori")
  }

  it should "pass rv32ui/sub 1-to-1" in {
    runCoreCosim("sub")
  }

  it should "pass rv32ui/slt 1-to-1" in {
    runCoreCosim("slt")
  }

  it should "pass rv32ui/slti 1-to-1" in {
    runCoreCosim("slti")
  }

  it should "pass rv32ui/sltiu 1-to-1" in {
    runCoreCosim("sltiu")
  }

  it should "pass rv32ui/sltu 1-to-1" in {
    runCoreCosim("sltu")
  }

  it should "pass rv32ui/sll 1-to-1" in {
    runCoreCosim("sll")
  }

  it should "pass rv32ui/slli 1-to-1" in {
    runCoreCosim("slli")
  }

  it should "pass rv32ui/srl 1-to-1" in {
    runCoreCosim("srl")
  }

  it should "pass rv32ui/srli 1-to-1" in {
    runCoreCosim("srli")
  }

  it should "pass rv32ui/sra 1-to-1" in {
    runCoreCosim("sra")
  }

  it should "pass rv32ui/srai 1-to-1" in {
    runCoreCosim("srai")
  }

  it should "pass rv32ui/bne 1-to-1" in {
    runCoreCosim("bne")
  }

  it should "pass rv32ui/blt 1-to-1" in {
    runCoreCosim("blt")
  }

  it should "pass rv32ui/bge 1-to-1" in {
    runCoreCosim("bge")
  }

  it should "pass rv32ui/bltu 1-to-1" in {
    runCoreCosim("bltu")
  }

  it should "pass rv32ui/bgeu 1-to-1" in {
    runCoreCosim("bgeu")
  }

  it should "pass rv32ui/jal 1-to-1" in {
    runCoreCosim("jal")
  }

  it should "pass rv32ui/jalr 1-to-1" in {
    runCoreCosim("jalr")
  }

  it should "pass rv32ui/lb 1-to-1" in {
    runCoreCosim("lb")
  }

  it should "pass rv32ui/lbu 1-to-1" in {
    runCoreCosim("lbu")
  }

  it should "pass rv32ui/lh 1-to-1" in {
    runCoreCosim("lh")
  }

  it should "pass rv32ui/lhu 1-to-1" in {
    runCoreCosim("lhu")
  }

  it should "pass rv32ui/sb 1-to-1" in {
    runCoreCosim("sb")
  }

  it should "pass rv32ui/sh 1-to-1" in {
    runCoreCosim("sh")
  }

  it should "pass rv32um/mul 1-to-1" in {
    runCoreCosim("mul", "rv32um")
  }

  it should "pass rv32um/mulh 1-to-1" in {
    runCoreCosim("mulh", "rv32um")
  }

  it should "pass rv32um/mulhsu 1-to-1" in {
    runCoreCosim("mulhsu", "rv32um")
  }

  it should "pass rv32um/mulhu 1-to-1" in {
    runCoreCosim("mulhu", "rv32um")
  }

  it should "pass rv32um/div 1-to-1" in {
    runCoreCosim("div", "rv32um")
  }

  it should "pass rv32um/divu 1-to-1" in {
    runCoreCosim("divu", "rv32um")
  }

  it should "pass rv32um/rem 1-to-1" in {
    runCoreCosim("rem", "rv32um")
  }

  it should "pass rv32um/remu 1-to-1" in {
    runCoreCosim("remu", "rv32um")
  }

  it should "pass rv32um/div 1-to-1 with T2's divider (D-081)" in {
    runCoreCosim("div", "rv32um", t2Div = true)
  }

  it should "pass rv32um/divu 1-to-1 with T2's divider (D-081)" in {
    runCoreCosim("divu", "rv32um", t2Div = true)
  }

  it should "pass rv32um/rem 1-to-1 with T2's divider (D-081)" in {
    runCoreCosim("rem", "rv32um", t2Div = true)
  }

  it should "pass rv32um/remu 1-to-1 with T2's divider (D-081)" in {
    runCoreCosim("remu", "rv32um", t2Div = true)
  }
}
