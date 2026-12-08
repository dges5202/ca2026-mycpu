// SPDX-License-Identifier: MIT
package ooo

import chisel3._
import chisel3.util._
import ooo.common.Redirect
import ooo.config.CoreConfig
import ooo.frontend.{Frontend, IdealICache}
import ooo.stubs._

/** Top-level OoO core: M2 FE + BP + rename; IQ/ROB/LSQ/exec still stubs. */
class Core(
    val conf: CoreConfig = CoreConfig.RsdMatched,
    val imemWords: Option[Seq[BigInt]] = None
) extends Module {
  implicit val c: CoreConfig = conf

  val io = IO(new Bundle {
    val hartId   = Input(UInt(32.W))
    val active   = Input(Bool())
    val redirect = Input(new Redirect)
    val stall    = Input(Bool())
    val commitOk = Output(Bool())
  })

  val frontend = Module(new Frontend)
  val iq       = Module(new IssueQueueStub)
  val rob      = Module(new RobStub)
  val lsq      = Module(new LsqStub)
  val exec     = Module(new ExecStub)

  imemWords match {
    case Some(words) =>
      val imem = Module(new IdealICache(words, conf.resetPc))
      frontend.io.imem <> imem.io
    case None =>
      frontend.io.imem.req.ready      := false.B
      frontend.io.imem.resp.valid     := false.B
      frontend.io.imem.resp.bits.data := 0.U
      frontend.io.imem.resp.bits.fault := false.B
  }

  frontend.io.active   := io.active
  frontend.io.redirect := io.redirect
  frontend.io.stall    := io.stall
  frontend.io.bpUpdValid   := false.B
  frontend.io.bpUpdPc      := 0.U
  frontend.io.bpUpdTarget  := 0.U
  frontend.io.bpUpdTaken   := false.B
  frontend.io.bpUpdIsCond  := false.B
  frontend.io.bpUpdPhtIdx  := 0.U
  frontend.io.bpUpdPhtPrev := 0.U
  frontend.io.ghRestore.valid := false.B
  frontend.io.ghRestore.bits  := 0.U
  frontend.io.rasRestore.valid := false.B
  frontend.io.rasRestore.bits.stack.foreach(_ := 0.U)
  frontend.io.rasRestore.bits.sp := 0.U

  val anyRenamed = frontend.io.out.map(_.valid).reduce(_ || _)
  iq.io.dispatchFire := anyRenamed
  rob.io.allocate    := iq.io.issueFire
  lsq.io.enq         := iq.io.issueFire
  exec.io.issue      := iq.io.issueFire

  io.commitOk := rob.io.commit && exec.io.done && lsq.io.deq
}

class CoreTop(
    conf: CoreConfig = CoreConfig.RsdMatched,
    imemWords: Option[Seq[BigInt]] = None
) extends Module {
  val io = IO(new Bundle {
    val active   = Input(Bool())
    val commitOk = Output(Bool())
  })
  val core = Module(new Core(conf, imemWords))
  core.io.hartId          := 0.U
  core.io.active          := io.active
  core.io.redirect.valid  := false.B
  core.io.redirect.target := 0.U
  core.io.stall           := false.B
  io.commitOk             := core.io.commitOk
}
