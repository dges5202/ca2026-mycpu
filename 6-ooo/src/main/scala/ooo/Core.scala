// SPDX-License-Identifier: MIT
package ooo

import chisel3._
import chisel3.util._
import ooo.commit.RecoveryManager
import ooo.common.{RasSnapshot, Redirect, UndoRecord}
import ooo.config.CoreConfig
import ooo.frontend.{Frontend, IdealICache}
import ooo.stubs._

/** Top-level OoO core: M2 FE/BP/rename + recovery manager; IQ/ROB/LSQ/exec stubs. */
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
    // Mispredict recovery hook (driven by EX later; tests can poke via recovery.start)
    val recoveryStart = Input(Valid(new Bundle {
      val target       = UInt(32.W)
      val gh           = UInt(c.historyBits.W)
      val ras          = new RasSnapshot
      val youngerCount = UInt(c.robTagBits.W)
    }))
    val recoveryUndoIn = Input(Vec(c.renameWidth, new UndoRecord))
    val recoveryBusy   = Output(Bool())
    val lastPenalty    = Output(UInt(16.W))
    val penaltyValid   = Output(Bool())
  })

  val frontend = Module(new Frontend)
  val recovery = Module(new RecoveryManager)
  val iq       = Module(new IssueQueueStub)
  val rob      = Module(new RobStub)
  val lsq      = Module(new LsqStub)
  val exec     = Module(new ExecStub)

  imemWords match {
    case Some(words) =>
      val imem = Module(new IdealICache(words, conf.resetPc))
      frontend.io.imem <> imem.io
    case None =>
      frontend.io.imem.req.ready       := false.B
      frontend.io.imem.resp.valid      := false.B
      frontend.io.imem.resp.bits.data  := 0.U
      frontend.io.imem.resp.bits.fault := false.B
  }

  recovery.io.start  := io.recoveryStart
  recovery.io.undoIn := io.recoveryUndoIn

  val feRedirect = Wire(new Redirect)
  feRedirect.valid  := io.redirect.valid || recovery.io.redirect.valid
  feRedirect.target := Mux(io.redirect.valid, io.redirect.target, recovery.io.redirect.target)

  frontend.io.active   := io.active && !recovery.io.busy
  frontend.io.redirect := feRedirect
  frontend.io.stall    := io.stall || recovery.io.busy
  frontend.io.undo     := recovery.io.undoOut
  frontend.io.bpUpdValid   := false.B
  frontend.io.bpUpdPc      := 0.U
  frontend.io.bpUpdTarget  := 0.U
  frontend.io.bpUpdTaken   := false.B
  frontend.io.bpUpdIsCond  := false.B
  frontend.io.bpUpdPhtIdx  := 0.U
  frontend.io.bpUpdPhtPrev := 0.U
  frontend.io.ghRestore    := recovery.io.ghRestore
  frontend.io.rasRestore   := recovery.io.rasRestore

  io.recoveryBusy  := recovery.io.busy
  io.lastPenalty   := recovery.io.lastPenalty
  io.penaltyValid  := recovery.io.penaltyValid

  val anyRenamed = frontend.io.out.map(_.valid).reduce(_ || _)
  iq.io.dispatchFire := anyRenamed && !recovery.io.busy
  rob.io.allocate    := iq.io.issueFire
  lsq.io.enq         := iq.io.issueFire
  exec.io.issue      := iq.io.issueFire

  io.commitOk := rob.io.commit && exec.io.done && lsq.io.deq
}

class CoreTop(
    conf: CoreConfig = CoreConfig.RsdMatched,
    imemWords: Option[Seq[BigInt]] = None
) extends Module {
  implicit val c: CoreConfig = conf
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
  core.io.recoveryStart.valid := false.B
  core.io.recoveryStart.bits.target := 0.U
  core.io.recoveryStart.bits.gh := 0.U
  core.io.recoveryStart.bits.ras := 0.U.asTypeOf(new RasSnapshot)
  core.io.recoveryStart.bits.youngerCount := 0.U
  core.io.recoveryUndoIn.foreach(_ := 0.U.asTypeOf(new UndoRecord))
  io.commitOk := core.io.commitOk
}
