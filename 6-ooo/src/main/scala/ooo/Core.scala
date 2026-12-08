// SPDX-License-Identifier: MIT
package ooo

import chisel3._
import ooo.config.CoreConfig
import ooo.stubs._

/** Top-level OoO core skeleton (M1). Submodules are stubs until later milestones. */
class Core(val conf: CoreConfig = CoreConfig.RsdMatched) extends Module {
  implicit val c: CoreConfig = conf

  val io = IO(new Bundle {
    val hartId   = Input(UInt(32.W))
    val commitOk = Output(Bool())
  })

  val frontend = Module(new FrontendStub)
  val rename   = Module(new RenameStub)
  val iq       = Module(new IssueQueueStub)
  val rob      = Module(new RobStub)
  val lsq      = Module(new LsqStub)
  val exec     = Module(new ExecStub)

  frontend.io.redirect := false.B
  rename.io.inValid.foreach(_ := frontend.io.fetchOk)
  iq.io.dispatchFire   := rename.io.outValid.reduce(_ || _)
  rob.io.allocate      := iq.io.issueFire
  lsq.io.enq           := iq.io.issueFire
  exec.io.issue        := iq.io.issueFire

  // Smoke: commit follows a trivial allocate path so elaboration has a sink.
  io.commitOk := rob.io.commit && exec.io.done && lsq.io.deq
}

/** Elaboration-only top for tests (no SoC yet). */
class CoreTop(conf: CoreConfig = CoreConfig.RsdMatched) extends Module {
  val io = IO(new Bundle {
    val commitOk = Output(Bool())
  })
  val core = Module(new Core(conf))
  core.io.hartId := 0.U
  io.commitOk    := core.io.commitOk
}
