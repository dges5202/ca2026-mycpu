// SPDX-License-Identifier: MIT
package ooo

import chisel3._
import chisel3.simulator.scalatest.ChiselSim
import ooo.config.CoreConfig
import ooo.soc.CoreSystem
import org.scalatest.flatspec.AnyFlatSpec

import java.nio.file.{Files, Path, Paths}
import java.nio.{ByteBuffer, ByteOrder}

/** M6 harness: Dhrystone / DureMark on `CoreSystem` (same load path as `ElfRunSpec`, D-095).
  *
  * Prefer freeze builds under `build/bench-sw/` (GCC 13.2, see `results/toolchain.txt`); fall back to
  * Lab MyCPU's `build/sw/...` for smoke. `perf:` lines are reported for IPC; functional checks use
  * `check: PASS` / checksum, not a fixed Lab `expected.txt` when loops differ.
  */
class BenchRunSpec extends AnyFlatSpec with ChiselSim with SharedSim[CoreSystem] {
  private val Base = BigInt("80000000", 16)
  implicit val c: CoreConfig = CoreConfig.RsdMatched.copy(resetPc = Base, gateUncondByPht = !sys.env.contains("BP_NOGATE"))

  protected def sharedModel(variant: Int) = new CoreSystem(c, memImage = Some((Base, 4 << 20)))

  private val root: Path = Paths.get(".").toAbsolutePath.normalize
  private val lab3: Path = Paths.get(sys.env.getOrElse("LAB3", "../ca2026-mycpu")).toAbsolutePath.normalize
  private val freezeSw: Path = root.resolve("build/bench-sw/sw/mycpu/rv32im_zicsr")
  private val labSw: Path    = lab3.resolve("build/sw/mycpu/rv32im_zicsr")

  private def segments(elf: Path): Seq[(BigInt, Array[Byte])] = {
    val f = Files.readAllBytes(elf)
    val b = ByteBuffer.wrap(f).order(ByteOrder.LITTLE_ENDIAN)
    require(f(0) == 0x7f && f(1) == 'E' && f(2) == 'L' && f(3) == 'F' && f(4) == 1 && f(5) == 1, s"$elf: not ELF32 LE")
    val phoff = b.getInt(28)
    val phsz  = b.getShort(42) & 0xffff
    val phn   = b.getShort(44) & 0xffff
    (0 until phn).flatMap { k =>
      val p = phoff + k * phsz
      if (b.getInt(p) != 1) None
      else {
        val off   = b.getInt(p + 4)
        val paddr = BigInt(b.getInt(p + 12).toLong & 0xffffffffL)
        val fsz   = b.getInt(p + 16)
        val msz   = b.getInt(p + 20)
        Some((paddr, f.slice(off, off + fsz) ++ Array.fill[Byte](msz - fsz)(0)))
      }
    }
  }

  private case class Result(exit: Int, console: String, cycles: Int, retired: Long, brExec: Long, brDec: Long)

  private def runElf(dut: CoreSystem, elf: Path, maxCycles: Int): Result = {
    dut.io.active.poke(false.B)
    dut.io.rxd.poke(true.B)
    dut.io.memInit.valid.poke(false.B)
    dut.io.memInit.bits.dataSide.poke(false.B)
    dut.reset.poke(true.B)
    dut.clock.step()
    dut.reset.poke(false.B)
    for ((addr, bytes) <- segments(elf)) {
      val lo  = addr & ~BigInt(7)
      val pad = (addr - lo).toInt
      val all = Array.fill[Byte](pad)(0) ++ bytes
      for (e <- 0 until (all.length + 7) / 8) {
        val v = (0 until 8).map(i => BigInt(all.lift(8 * e + i).getOrElse(0.toByte) & 0xff) << (8 * i)).sum
        dut.io.memInit.valid.poke(true.B)
        dut.io.memInit.bits.addr.poke((lo + 8 * e).U)
        dut.io.memInit.bits.data.poke(v.U)
        dut.clock.step()
      }
    }
    dut.io.memInit.valid.poke(false.B)
    dut.io.active.poke(true.B)
    val console = new StringBuilder
    var exit    = -1
    var cyc     = 0
    var retired = 0L
    var brExec  = 0L
    var brDec   = 0L
    // BENCH_DECLOG=<dir>: decode-redirect events (pc, kind) of this run, file <dir>/<elf name>.decflush
    val decLog = sys.env.get("BENCH_DECLOG").map(d => { Files.createDirectories(Paths.get(d)); new java.io.PrintWriter(Paths.get(d).resolve(elf.getFileName.toString + ".decflush").toFile) })
    while (exit < 0 && cyc < maxCycles) {
      if (dut.io.putc.valid.peek().litToBoolean) console += dut.io.putc.bits.peek().litValue.toChar
      if (dut.io.exit.valid.peek().litToBoolean) exit = dut.io.exit.bits.peek().litValue.toInt
      for (i <- 0 until c.commitWidth) if (dut.io.commitTrace(i).valid.peek().litToBoolean) retired += 1
      if (dut.io.brMissExec.peek().litToBoolean) brExec += 1
      if (dut.io.brMissDecode.peek().litToBoolean) {
        brDec += 1
        decLog.foreach(_.println(f"DECFLUSH pc=${dut.io.brDecodePc.peek().litValue}%08x kind=${dut.io.brDecodeKind.peek().litValue}"))
      }
      dut.clock.step()
      cyc += 1
    }
    decLog.foreach(_.close())
    Result(exit, console.toString, cyc, retired, brExec, brDec)
  }

  /** Freeze build first (`build/bench-sw`), else Lab MyCPU build. */
  private def elfOrCancel(name: String): Path = {
    val candidates = Seq(freezeSw.resolve(s"$name.elf"), labSw.resolve(s"$name.elf"))
    val p = candidates.find(Files.isRegularFile(_))
    assume(
      p.isDefined,
      s"$name.elf not found under $freezeSw or $labSw — build freeze: " +
        s"`make -C ../ca2026-mycpu/software PLATFORM=mycpu ARCH=rv32im_zicsr LOOPS=2000 dhrystone RISCV=/usr CROSS=riscv64-unknown-elf- BUILD=$$PWD/build/bench-sw`"
    )
    p.get
  }

  private def parsePerf(console: String): (Option[Long], Option[Long]) = {
    val cyc = """perf: cycles\s+(\d+)""".r.findFirstMatchIn(console).map(_.group(1).toLong)
      .orElse("""perf: Cycles\s+:\s+(\d+)""".r.findFirstMatchIn(console).map(_.group(1).toLong))
    val ins = """perf: instret\s+(\d+)""".r.findFirstMatchIn(console).map(_.group(1).toLong)
      .orElse("""perf: Instret\s+:\s+(\d+)""".r.findFirstMatchIn(console).map(_.group(1).toLong))
    (cyc, ins)
  }

  private def noteRun(name: String, elf: Path, r: Result, note: scala.collection.mutable.ArrayBuffer[String]): Unit = {
    val (pcyc, pins) = parsePerf(r.console)
    val src = if (elf.startsWith(freezeSw)) "freeze" else "lab-smoke"
    note += f"$name ($src ${elf.getFileName}): exit ${r.exit}, ${r.retired} retired in ${r.cycles} sim cycles (commit IPC=${r.retired.toDouble / r.cycles.max(1)}%.3f)"
    (pcyc, pins) match {
      case (Some(cyc), Some(i)) if cyc > 0 =>
        note += f"  timed region: Δinstret=$i Δmcycle=$cyc IPC=${i.toDouble / cyc}%.4f"
      case _ =>
        note += "  timed region: no perf: cycles/instret lines"
    }
    val k = r.retired.max(1).toDouble / 1000
    note += f"  whole-sim: br_miss(exec)=${r.brExec} (${r.brExec / k}%.3f MPKI) br@decode=${r.brDec} (${r.brDec / k}%.3f MPKI) commits=${r.retired}"

  }

  /** `BENCH_ONLY=coremark,dhrystone` limits which bodies run (they share one model). */
  private val only: Set[String] = sys.env.get("BENCH_ONLY").map(_.split(',').map(_.trim).filter(_.nonEmpty).toSet).getOrElse(Set.empty)
  private def want(n: String): Boolean = only.isEmpty || only.contains(n)

  if (want("dhrystone")) "Dhrystone" should "PASS on CoreSystem and print timed IPC" in report("dhrystone")
  if (want("dhrystone")) shared("dhrystone") { (dut, note) =>
    val elf = elfOrCancel("dhrystone")
    val r   = runElf(dut, elf, 50000000)
    noteRun("dhrystone", elf, r, note)
    note += s"console:\n${r.console.trim}"
    assert(r.exit == 0, s"exit ${r.exit} (1: check FAIL; -1: no EXIT in ${r.cycles} cycles)")
    assert(r.console.contains("check: PASS"), "missing check: PASS")
    val (pcyc, pins) = parsePerf(r.console)
    assert(pcyc.exists(_ > 0) && pins.exists(_ > 0), "missing perf: cycles / instret")
    assert(pins.exists(_ >= 100000), s"timed region too short for fair measure (${pins.get} instret; need ≥100000)")
  }

  if (want("duremark")) "DureMark (CoreMark-class interim)" should "match checksum and print timed IPC" in report("duremark")
  if (want("duremark")) shared("duremark") { (dut, note) =>
    val elf = elfOrCancel("duremark")
    val r   = runElf(dut, elf, 50000000)
    noteRun("duremark", elf, r, note)
    note += s"console:\n${r.console.trim}"
    assert(r.exit == 0, s"exit ${r.exit} (-1: no EXIT in ${r.cycles} cycles)")
    assert(r.console.contains("Checksum        : 1111990183"), "checksum mismatch")
    val (pcyc, pins) = parsePerf(r.console)
    assert(pcyc.exists(_ > 0) && pins.exists(_ > 0), "missing perf: Cycles / Instret")
  }

  if (want("coremark")) "Official CoreMark" should "validate CRCs and print timed IPC" in report("coremark")
  if (want("coremark")) shared("coremark") { (dut, note) =>
    val elf = elfOrCancel("coremark")
    val r   = runElf(dut, elf, 50000000)
    noteRun("coremark", elf, r, note)
    note += s"console:\n${r.console.trim}"
    assert(r.exit == 0, s"exit ${r.exit} (-1: no EXIT in ${r.cycles} cycles)")
    assert(r.console.contains("Correct operation validated"), "CoreMark validation failed")
    assert(r.console.contains("[0]crcfinal      : 0xe714"), "unexpected crcfinal")
    val (pcyc, pins) = parsePerf(r.console)
    assert(pcyc.exists(_ > 0) && pins.exists(_ > 0), "missing perf: Cycles / Instret")
  }

  /** `BENCH_PADS=0,128,...`: the CoreMark layout variants `coremark-pad<N>.elf` (D-097, `PAD=N scripts/build-coremark-mycpu.sh`). */
  for (pad <- sys.env.get("BENCH_PADS").toSeq.flatMap(_.split(',').map(_.trim).filter(_.nonEmpty))) {
    s"CoreMark layout pad $pad" should "validate CRCs and print timed IPC" in report(s"coremark-pad$pad")
    shared(s"coremark-pad$pad") { (dut, note) =>
      val elf = elfOrCancel(s"coremark-pad$pad")
      val r   = runElf(dut, elf, 50000000)
      noteRun(s"coremark-pad$pad", elf, r, note)
      assert(r.exit == 0 && r.console.contains("Correct operation validated"), "CoreMark validation failed")
    }
  }
}
