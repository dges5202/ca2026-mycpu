// SPDX-License-Identifier: MIT
package ooo.soc

import circt.stage.ChiselStage
import ooo.config.CoreConfig

/** Write the SystemVerilog of the benchmark system for the C++ harness (`sim/bench_main.cpp`, D-102).
  *
  * Same system as `EmbenchRunSpec` / `BenchRunSpec`: `RsdMatched`, code at 0x80000000, 4 MiB of RAM loaded through
  * `io.memInit`. `BP_NOGATE=1` turns the D-098 PHT gate off, as in the specs;
  * `FRONT_STAGES=7` sets `frontEndStages`; `PIPE_LOG=1`
  * adds the log for `scripts/kanata.py`; `SYNTH=1` leaves out the `mhpmcounter`s, as the spec asks for synthesis.
  *
  * {{{ sbt "runMain ooo.soc.EmitCoreSystem <output directory> [configuration name, default RsdMatched]" }}}
  */
object EmitCoreSystem {
  def main(args: Array[String]): Unit = {
    val base = BigInt("80000000", 16)
    implicit val c: CoreConfig =
      CoreConfig.named(args.lift(1).getOrElse("RsdMatched")) match {
        case n => n.copy(resetPc = base, gateUncondByPht = n.gateUncondByPht && !sys.env.contains("BP_NOGATE"),
          frontEndStages = sys.env.get("FRONT_STAGES").fold(n.frontEndStages)(_.toInt),
          pipeLog = sys.env.contains("PIPE_LOG"), hpmCounters = if (sys.env.contains("SYNTH")) 0 else n.hpmCounters)
      }
    ChiselStage.emitSystemVerilogFile(
      new CoreSystem(c, memImage = Some((base, 4 << 20))),
      args = Array("--target-dir", args(0)),
      firtoolOpts = Array("-disable-all-randomization", "-strip-debug-info", "-enable-layers=Verification,Verification.Assert")
    )
  }
}
