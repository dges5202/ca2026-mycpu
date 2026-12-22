// SPDX-License-Identifier: MIT
package ooo

import chisel3._
import chisel3.simulator.scalatest.ChiselSim
import ooo.config.CoreConfig
import ooo.soc.CoreSystem
import org.scalatest.flatspec.AnyFlatSpec

import java.nio.file.{Files, Path, Paths}
import java.nio.{ByteBuffer, ByteOrder}

/** Whole programs (ELF files) on the core with T5's devices: the `fence.i` paths of the spec, Lab MyCPU's
  * `jit` program and ACT4's Zifencei test (M5). The ELF files are the ones Lab MyCPU builds
  * (`make` in `software/`, `make -C tests/act4 elfs TASK=3`), from `$LAB3` or the Lab repository that holds `6-ooo/` (`..`);
  * a test whose file is not there is canceled.
  *
  * One compiled model (D-095): RAM at 0x8000_0000, 4 MiB as Lab MyCPU's `link.ld`; each run resets the
  * core and writes the ELF's segments through `io.memInit`, then the core runs from 0x8000_0000 until the
  * program writes SimCtrl `EXIT`.
  */
class ElfRunSpec extends AnyFlatSpec with ChiselSim with SharedSim[CoreSystem] {
  private val Base = BigInt("80000000", 16)
  implicit val c: CoreConfig = ooo.TestConfig.base.copy(resetPc = Base)

  protected def sharedModel(variant: Int) = new CoreSystem(c, memImage = Some((Base, 4 << 20)))

  private val lab3: Path = Paths.get(sys.env.getOrElse("LAB3", "..")).toAbsolutePath.normalize

  /** The loadable segments of a 32-bit little-endian ELF: (address, bytes), with the zeros of `.bss`. */
  private def segments(elf: Path): Seq[(BigInt, Array[Byte])] = {
    val f = Files.readAllBytes(elf)
    val b = ByteBuffer.wrap(f).order(ByteOrder.LITTLE_ENDIAN)
    require(f(0) == 0x7f && f(1) == 'E' && f(2) == 'L' && f(3) == 'F' && f(4) == 1 && f(5) == 1, s"$elf: not ELF32 LE")
    val phoff = b.getInt(28)
    val phsz  = b.getShort(42) & 0xffff
    val phn   = b.getShort(44) & 0xffff
    (0 until phn).flatMap { k =>
      val p = phoff + k * phsz
      if (b.getInt(p) != 1) None // PT_LOAD only
      else {
        val off   = b.getInt(p + 4)
        val paddr = BigInt(b.getInt(p + 12).toLong & 0xffffffffL)
        val fsz   = b.getInt(p + 16)
        val msz   = b.getInt(p + 20)
        Some((paddr, f.slice(off, off + fsz) ++ Array.fill[Byte](msz - fsz)(0)))
      }
    }
  }

  private case class Result(exit: Int, console: String, cycles: Int, retired: Long)

  /** Resets the system, loads `elf` and runs it until it writes `EXIT` or `maxCycles` pass. */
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
      // whole 8-byte entries: the bytes around a segment are 0 (the segments of these ELF files start on
      // page boundaries)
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
    while (exit < 0 && cyc < maxCycles) {
      if (dut.io.putc.valid.peek().litToBoolean) console += dut.io.putc.bits.peek().litValue.toChar
      if (dut.io.exit.valid.peek().litToBoolean) exit = dut.io.exit.bits.peek().litValue.toInt
      for (i <- 0 until c.commitWidth) if (dut.io.commitTrace(i).valid.peek().litToBoolean) retired += 1
      dut.clock.step()
      cyc += 1
    }
    Result(exit, console.toString, cyc, retired)
  }

  private def elfOrCancel(rel: String): Path = {
    val p = lab3.resolve(rel)
    assume(Files.isRegularFile(p), s"$p not found: build it in Lab MyCPU, or set LAB3")
    p
  }

  private def noteRun(name: String, r: Result, note: scala.collection.mutable.ArrayBuffer[String]): Unit =
    note += f"$name: exit ${r.exit}, ${r.retired} instructions in ${r.cycles} cycles (IPC=${r.retired.toDouble / r.cycles}%.3f)"

  "Lab MyCPU's jit program" should "run code it writes after fence.i, print and exit 42" in report("jit")
  shared("jit") { (dut, note) =>
    val dir  = "software/programs/jit"
    val elf  = elfOrCancel("build/sw/mycpu/rv32im_zicsr/jit.elf")
    val want = new String(Files.readAllBytes(lab3.resolve(s"$dir/expected.txt")))
    val code = new String(Files.readAllBytes(lab3.resolve(s"$dir/expected.exit"))).trim.toInt
    val r    = runElf(dut, elf, 2000000)
    noteRun("jit", r, note)
    note += s"console: ${r.console.trim}"
    assert(r.exit == code, s"exit code ${r.exit} (want $code; -1: no EXIT in ${r.cycles} cycles)")
    assert(r.console == want, "console output")
  }

  "ACT4's Zifencei test" should "pass on the core (exit 0, RVCP-SUMMARY: TEST PASSED)" in report("act4-zifencei")
  shared("act4-zifencei") { (dut, note) =>
    val elf = elfOrCancel("build/act4/mycpu-t3/elfs/rv32i/Zifencei/Zifencei-fence.i-00.elf")
    val r   = runElf(dut, elf, 2000000)
    noteRun("Zifencei-fence.i-00", r, note)
    note += s"console: ${r.console.trim}"
    assert(r.exit == 0, s"exit code ${r.exit} (1: a self-check failed; -1: no EXIT in ${r.cycles} cycles)")
    assert(r.console.contains("TEST PASSED"), "no TEST PASSED line")
  }
}
