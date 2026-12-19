// SPDX-License-Identifier: MIT
package ooo

import chisel3._
import chisel3.simulator.scalatest.ChiselSim
import ooo.config.CoreConfig
import ooo.soc.CoreSystem
import org.scalatest.flatspec.AnyFlatSpec

import java.nio.file.{Files, Path, Paths}
import java.nio.{ByteBuffer, ByteOrder}

/** M6: Embench-IoT integer benches on `CoreSystem` (Lab link.ld ELFs from `scripts/build-embench-mycpu.sh`). */
class EmbenchRunSpec extends AnyFlatSpec with ChiselSim with SharedSim[CoreSystem] {
  private val Base = BigInt("80000000", 16)
  implicit val c: CoreConfig = CoreConfig.RsdMatched.copy(resetPc = Base, gateUncondByPht = !sys.env.contains("BP_NOGATE"))

  protected def sharedModel(variant: Int) = new CoreSystem(c, memImage = Some((Base, 4 << 20)))

  private val root: Path     = Paths.get(".").toAbsolutePath.normalize
  private val freezeSw: Path = root.resolve("build/bench-sw/sw/mycpu/rv32im_zicsr")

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

  private case class Result(exit: Int, console: String, cycles: Int, retired: Long, brExec: Long, brDec: Long, icMiss: Long, viol: Long)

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
    var lastPc  = BigInt(0)
    var brExec, brDec, icMiss = 0L
    while (exit < 0 && cyc < maxCycles) {
      if (dut.io.putc.valid.peek().litToBoolean) console += dut.io.putc.bits.peek().litValue.toChar
      if (dut.io.exit.valid.peek().litToBoolean) exit = dut.io.exit.bits.peek().litValue.toInt
      for (i <- 0 until c.commitWidth) if (dut.io.commitTrace(i).valid.peek().litToBoolean) { retired += 1; lastPc = dut.io.commitTrace(i).bits.pc.peek().litValue }
      if (dut.io.brMissExec.peek().litToBoolean) brExec += 1
      if (dut.io.brMissDecode.peek().litToBoolean) brDec += 1
      if (dut.io.icMiss.peek().litToBoolean) icMiss += 1
      if (cyc % 500000 == 0 && cyc > 0) println(f"[progress ${elf.getFileName}] cycle $cyc retired $retired lastPc 0x$lastPc%08x")
      dut.clock.step()
      cyc += 1
    }
    Result(exit, console.toString, cyc, retired, brExec, brDec, icMiss, dut.io.violationCount.peek().litValue.toLong)
  }

  private def parsePerf(console: String): (Option[Long], Option[Long]) = {
    val cyc = """perf: Cycles\s+:\s+(\d+)""".r.findFirstMatchIn(console).map(_.group(1).toLong)
    val ins = """perf: Instret\s+:\s+(\d+)""".r.findFirstMatchIn(console).map(_.group(1).toLong)
    (cyc, ins)
  }

  /** `EMBENCH_ONLY=crc32` (comma list) limits SharedSim bodies — one Verilator model still. */
  private val only: Set[String] = sys.env.get("EMBENCH_ONLY").map(_.split(',').map(_.trim).filter(_.nonEmpty).toSet).getOrElse(Set.empty)

  private def want(name: String): Boolean = only.isEmpty || only.contains(name)

  private def runBench(name: String)(dut: CoreSystem, note: scala.collection.mutable.ArrayBuffer[String]): Unit = {
    val elf = freezeSw.resolve(s"embench-$name.elf")
    assume(Files.isRegularFile(elf), s"$elf missing — run scripts/build-embench-mycpu.sh $name")
    val r = runElf(dut, elf, 80000000)
    val (pcyc, pins) = parsePerf(r.console)
    note += f"$name: exit ${r.exit}, ${r.retired} retired in ${r.cycles} sim cycles"
    note += f"  whole-sim: br_miss(exec)=${r.brExec} br@decode=${r.brDec} I$$miss=${r.icMiss} violations=${r.viol} commits=${r.retired}"
    (pcyc, pins) match {
      case (Some(cyc), Some(i)) if cyc > 0 =>
        note += f"  timed region: Δinstret=$i Δmcycle=$cyc IPC=${i.toDouble / cyc}%.4f"
      case _ =>
        note += "  timed region: no perf lines"
    }
    note += s"console:\n${r.console.trim}"
    assert(r.exit == 0, s"exit ${r.exit} (-1: no EXIT in ${r.cycles} cycles)")
    assert(r.console.contains("Embench verify: OK"), "verify failed")
    assert(pcyc.exists(_ > 0) && pins.exists(_ > 0), "missing perf: Cycles / Instret")
  }

  /** The 15 integer Embench-IoT benches (D-046: cubic, minver, nbody, st are soft-float). */
  private val integerBenches = Seq(
    "aha-mont64", "crc32", "edn", "huffbench", "matmult-int", "nettle-aes", "nettle-sha256", "nsichneu",
    "picojpeg", "qrduino", "sglib-combined", "slre", "statemate", "ud", "wikisort"
  )
  for (b <- integerBenches if want(b)) {
    s"Embench $b" should "verify and print timed IPC" in report(b)
    shared(b)(runBench(b))
  }
}
