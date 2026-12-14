// SPDX-License-Identifier: MIT
package ooo

import chisel3._
import chisel3.simulator.scalatest.ChiselSim
import ooo.config.CoreConfig
import org.scalatest.flatspec.AnyFlatSpec

import java.nio.file.{Files, Paths}
import scala.jdk.CollectionConverters._
import scala.sys.process._

/** Runs `verif/probe/latency.S` on Core and on RSD and prints the latencies side by side
  * (`scripts/latency_probe.py`). It checks the committed PCs of both against Spike. The latencies
  * themselves are reported, not checked; the results are in `docs/02-rsd-matched-params.md`.
  */
class LatencyProbeSpec extends AnyFlatSpec with ChiselSim {
  private val out = Paths.get("build/latency-probe")

  private def script(step: String): String = {
    val sb = new StringBuilder
    val rc = Seq("python3", "scripts/latency_probe.py", step).!(ProcessLogger(l => { sb.append(l).append('\n'); () }))
    assert(rc == 0, s"latency_probe.py $step failed:\n$sb")
    sb.toString
  }

  "Latency probe" should "run on MyCPU and RSD and report both" in {
    script("build")
    val sym = Files.readAllLines(out.resolve("symbols.txt")).asScala.map(_.split(" ")).map(a => a(0) -> BigInt(a(1), 16)).toMap
    val raw   = Files.readAllBytes(out.resolve("mycpu.bin")).map(_ & 0xff).toSeq
    val bytes = raw ++ Seq.fill(16 + (16 - raw.size % 16) % 16)(0)
    assert(bytes.size <= 8192, "the probe must fit IdealDMem")
    val words = bytes.grouped(4).map(b => b.zipWithIndex.map { case (v, i) => BigInt(v) << (8 * i) }.sum).toSeq
    val base  = BigInt("80002000", 16)
    implicit val c: CoreConfig = CoreConfig.RsdMatched.copy(resetPc = sym("_start"))

    simulate(new Core(c, Some(words), Some(base), Some((base, bytes)))) { dut =>
      dut.io.hartId.poke(0.U)
      dut.io.active.poke(true.B)
      dut.io.redirect.valid.poke(false.B)
      dut.io.redirect.target.poke(0.U)
      dut.io.stall.poke(false.B)
      dut.io.msip.poke(false.B)
      dut.io.mtip.poke(false.B)
      dut.io.meip.poke(false.B)
      dut.io.recoveryStart.valid.poke(false.B)
      val csv  = new StringBuilder
      var cyc  = 0
      var done = false
      while (!done && cyc < 20000) {
        dut.clock.step()
        cyc += 1
        for (t <- dut.io.commitTrace if t.valid.peek().litToBoolean) {
          val pc = t.bits.pc.peek().litValue
          csv.append(f"$cyc,${pc.toLong}%08x%n")
          done ||= pc == sym("probe_done")
        }
      }
      assert(done, s"the probe did not finish in $cyc cycles")
      Files.writeString(out.resolve("mycpu.csv"), csv.toString)
    }
    script("rsd")
    script("report").linesIterator.foreach(info(_))
  }
}
