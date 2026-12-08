// SPDX-License-Identifier: MIT
package ooo

import chisel3._
import chisel3.util._
import ooo.commit.{RecoveryManager, Rob, RobComplete}
import ooo.common.{RasSnapshot, Redirect, UndoRecord}
import ooo.config.CoreConfig
import ooo.csr.RetireCounters
import ooo.frontend.{Frontend, IdealICache}
import ooo.stubs._

/** OoO core: M2 FE/BP/rename + M3 ROB; IQ/LSQ/exec still stubs (auto-complete into ROB). */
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
    val commitPc = Output(Vec(c.commitWidth, Valid(UInt(32.W))))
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
    val trapValid      = Output(Bool())
    val mcycle         = Output(UInt(64.W))
    val minstret       = Output(UInt(64.W))
  })

  val frontend = Module(new Frontend)
  val recovery = Module(new RecoveryManager)
  val rob      = Module(new Rob)
  val counters = Module(new RetireCounters)
  val iq       = Module(new IssueQueueStub)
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

  val robStall = !rob.io.enqReady
  frontend.io.active   := io.active && !recovery.io.busy
  frontend.io.redirect := feRedirect
  frontend.io.stall    := io.stall || recovery.io.busy || robStall
  frontend.io.undo     := recovery.io.undoOut
  frontend.io.commit   := rob.io.commit
  frontend.io.bpUpdValid   := false.B
  frontend.io.bpUpdPc      := 0.U
  frontend.io.bpUpdTarget  := 0.U
  frontend.io.bpUpdTaken   := false.B
  frontend.io.bpUpdIsCond  := false.B
  frontend.io.bpUpdPhtIdx  := 0.U
  frontend.io.bpUpdPhtPrev := 0.U
  frontend.io.ghRestore    := recovery.io.ghRestore
  frontend.io.rasRestore   := recovery.io.rasRestore

  // Dispatch renamed ops into ROB
  for (i <- 0 until c.renameWidth) {
    val u = frontend.io.out(i)
    rob.io.enq(i).valid         := u.valid && !recovery.io.busy
    rob.io.enq(i).bits.pc       := u.pc
    rob.io.enq(i).bits.inst     := u.inst
    rob.io.enq(i).bits.lrd      := u.lrd
    rob.io.enq(i).bits.prd      := u.prd
    rob.io.enq(i).bits.stalePrd := u.stalePrd
    rob.io.enq(i).bits.hasRd    := u.hasRd
    rob.io.enq(i).bits.serialize := u.serialize
    rob.io.enq(i).bits.exception := u.fault
    rob.io.enq(i).bits.cause    := 1.U // instruction access fault placeholder
  }

  // Stub path: mark complete next cycle via exec stub pulse
  val anyDisp = frontend.io.out.map(_.valid).reduce(_ || _) && rob.io.enqReady
  iq.io.dispatchFire := anyDisp
  lsq.io.enq         := iq.io.issueFire
  exec.io.issue      := iq.io.issueFire

  for (i <- 0 until rob.io.complete.length) {
    rob.io.complete(i).valid := false.B
    rob.io.complete(i).bits  := 0.U.asTypeOf(new RobComplete)
  }
  // Auto-complete allocated tags same cycle (M3 smoke until real EX)
  for (i <- 0 until c.renameWidth) {
    rob.io.complete(i).valid            := rob.io.enq(i).valid && rob.io.enqReady
    rob.io.complete(i).bits.robTag      := rob.io.enqTags(i)
    rob.io.complete(i).bits.exception   := rob.io.enq(i).bits.exception
    rob.io.complete(i).bits.cause       := rob.io.enq(i).bits.cause
  }

  rob.io.flushTag.valid := recovery.io.redirect.valid
  rob.io.flushTag.bits  := 0.U // full recovery supplies undo list separately for now

  io.recoveryBusy := recovery.io.busy
  io.lastPenalty  := recovery.io.lastPenalty
  io.penaltyValid := recovery.io.penaltyValid
  io.trapValid    := rob.io.trapValid

  val nRetire = PopCount(VecInit(rob.io.commit.map(_.valid)).asUInt)
  counters.io.retireCount    := nRetire
  counters.io.trapTaken      := rob.io.trapValid
  counters.io.inhibitCycle   := false.B
  counters.io.inhibitInstret := false.B
  io.mcycle   := counters.io.mcycle
  io.minstret := counters.io.minstret

  for (i <- 0 until c.commitWidth) {
    io.commitPc(i).valid := rob.io.commit(i).valid
    io.commitPc(i).bits  := rob.io.commit(i).bits.pc
  }
  io.commitOk := rob.io.commit.map(_.valid).reduce(_ || _)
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
