// SPDX-License-Identifier: MIT
package ooo

import chisel3._
import chisel3.util._
import ooo.commit.{RecoveryManager, Rob, RobComplete}
import ooo.common.{AgeTag, MicroOp, RasSnapshot, Redirect, UndoRecord}
import ooo.config.CoreConfig
import ooo.csr.{CsrCommand, CsrFile, CsrOp, CycleStatus, HpmClassifier}
import ooo.exec.{IntAlu, IssueQueue, PhysicalRegFile}
import ooo.frontend.{Frontend, IdealICache}
import ooo.stubs._

/** Per-commit architectural trace record for co-sim (pc, rd, rdVal). */
class CommitTrace extends Bundle {
  val pc    = UInt(32.W)
  val rd    = UInt(5.W)
  val rdVal = UInt(32.W)
}

/** OoO core: M2 FE/BP/rename + M3 ROB + adapted Lab CsrFile + IntALU/IQ/PRF backend. */
class Core(
    val conf: CoreConfig = CoreConfig.RsdMatched,
    val imemWords: Option[Seq[BigInt]] = None,
    val imemBase: Option[BigInt] = None
) extends Module {
  implicit val c: CoreConfig = conf

  val io = IO(new Bundle {
    val hartId         = Input(UInt(32.W))
    val active         = Input(Bool())
    val redirect       = Input(new Redirect)
    val stall          = Input(Bool())
    val commitOk       = Output(Bool())
    val commitPc       = Output(Vec(c.commitWidth, Valid(UInt(32.W))))
    val commitTrace    = Output(Vec(c.commitWidth, Valid(new CommitTrace)))
    val recoveryStart  = Input(Valid(new Bundle {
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
    val handlerPc      = Output(UInt(32.W))
    val irqValid       = Output(Bool())
  })

  val frontend = Module(new Frontend)
  val recovery = Module(new RecoveryManager)
  val rob      = Module(new Rob)
  val csr      = Module(new CsrFile(conf.resetPc.toLong))
  val hpm      = Module(new HpmClassifier)
  val prf      = Module(new PhysicalRegFile(readPorts = 4 + c.commitWidth, writePorts = 2, bypass = false))
  val iq       = Module(new IssueQueue(issuePorts = 2))
  val alus     = Seq.fill(2)(Module(new IntAlu))
  val lsq      = Module(new LsqStub)

  imemWords match {
    case Some(words) =>
      val imem = Module(new IdealICache(words, imemBase.getOrElse(conf.resetPc)))
      frontend.io.imem <> imem.io
    case None =>
      frontend.io.imem.req.ready       := false.B
      frontend.io.imem.resp.valid      := false.B
      frontend.io.imem.resp.bits.data  := 0.U
      frontend.io.imem.resp.bits.fault := false.B
  }

  recovery.io.start  := io.recoveryStart
  recovery.io.undoIn := io.recoveryUndoIn

  val exMispValid  = Wire(Bool())
  val exMispTag    = Wire(UInt(c.robTagBits.W))
  val exMispTarget = Wire(UInt(32.W))
  val exMispGh     = Wire(UInt(c.historyBits.W))

  val feRedirect = Wire(new Redirect)
  feRedirect.valid  := io.redirect.valid || recovery.io.redirect.valid || exMispValid
  feRedirect.target := MuxCase(
    exMispTarget,
    Seq(
      io.redirect.valid          -> io.redirect.target,
      recovery.io.redirect.valid -> recovery.io.redirect.target
    )
  )

  val backStall = !rob.io.enqReady || !iq.io.enqReady || exMispValid
  frontend.io.active   := io.active && !recovery.io.busy
  frontend.io.redirect := feRedirect
  frontend.io.stall    := io.stall || recovery.io.busy || backStall
  frontend.io.undo     := Mux(rob.io.walkBusy, rob.io.undoOut, recovery.io.undoOut)
  frontend.io.commit   := rob.io.commit
  frontend.io.bpUpdValid   := false.B
  frontend.io.bpUpdPc      := 0.U
  frontend.io.bpUpdTarget  := 0.U
  frontend.io.bpUpdTaken   := false.B
  frontend.io.bpUpdIsCond  := false.B
  frontend.io.bpUpdPhtIdx  := 0.U
  frontend.io.bpUpdPhtPrev := 0.U
  frontend.io.ghRestore.valid := recovery.io.ghRestore.valid || exMispValid
  frontend.io.ghRestore.bits  := Mux(recovery.io.ghRestore.valid, recovery.io.ghRestore.bits, exMispGh)
  frontend.io.rasRestore   := recovery.io.rasRestore

  val dispReady = !recovery.io.busy && !exMispValid && rob.io.enqReady && iq.io.enqReady
  for (i <- 0 until c.renameWidth) {
    val u = frontend.io.out(i)
    val v = u.valid && dispReady
    rob.io.enq(i).valid          := v
    rob.io.enq(i).bits.pc        := u.pc
    rob.io.enq(i).bits.inst      := u.inst
    rob.io.enq(i).bits.lrd       := u.lrd
    rob.io.enq(i).bits.prd       := u.prd
    rob.io.enq(i).bits.stalePrd  := u.stalePrd
    rob.io.enq(i).bits.hasRd     := u.hasRd
    rob.io.enq(i).bits.serialize := u.serialize
    rob.io.enq(i).bits.exception := u.fault
    rob.io.enq(i).bits.cause     := 1.U

    val iqOp = Wire(new MicroOp)
    iqOp := u
    iqOp.robTag := rob.io.enqTags(i)
    iq.io.enq(i).valid := v
    iq.io.enq(i).bits  := iqOp

    prf.io.allocClear(i).valid := v && u.hasRd
    prf.io.allocClear(i).bits  := u.prd
  }

  val misp0 = iq.io.issue(0).valid && alus(0).io.out.mispredict
  val misp1 = iq.io.issue(1).valid && alus(1).io.out.mispredict
  val use0  = misp0 && (!misp1 || AgeTag.isOlder(iq.io.issue(0).bits.robTag, iq.io.issue(1).bits.robTag, c.robTagBits))
  exMispValid  := misp0 || misp1
  exMispTag    := Mux(use0, iq.io.issue(0).bits.robTag, iq.io.issue(1).bits.robTag)
  exMispTarget := Mux(use0, alus(0).io.out.target, alus(1).io.out.target)
  exMispGh     := Mux(use0, iq.io.issue(0).bits.ghSnap, iq.io.issue(1).bits.ghSnap)

  iq.io.readyMask      := prf.io.readyMask
  iq.io.flushTag.valid := recovery.io.redirect.valid || exMispValid
  iq.io.flushTag.bits  := Mux(recovery.io.redirect.valid, 0.U, exMispTag)
  lsq.io.enq           := false.B

  rob.io.flushTag.valid := recovery.io.redirect.valid || exMispValid
  rob.io.flushTag.bits  := Mux(recovery.io.redirect.valid, 0.U, exMispTag)

  for (i <- 0 until rob.io.complete.length) {
    rob.io.complete(i).valid := false.B
    rob.io.complete(i).bits  := 0.U.asTypeOf(new RobComplete)
  }

  for (p <- 0 until 2) {
    val iss = iq.io.issue(p)
    prf.io.read(2 * p).addr     := iss.bits.prs1
    prf.io.read(2 * p + 1).addr := iss.bits.prs2

    alus(p).io.pc         := iss.bits.pc
    alus(p).io.inst       := iss.bits.inst
    alus(p).io.rs1Val     := prf.io.read(2 * p).data
    alus(p).io.rs2Val     := prf.io.read(2 * p + 1).data
    alus(p).io.predTaken  := iss.bits.predTaken
    alus(p).io.predTarget := iss.bits.predTarget

    prf.io.write(p).en   := iss.valid && iss.bits.hasRd
    prf.io.write(p).addr := iss.bits.prd
    prf.io.write(p).data := alus(p).io.out.rdVal

    rob.io.complete(p).valid          := iss.valid
    rob.io.complete(p).bits.robTag    := iss.bits.robTag
    rob.io.complete(p).bits.exception := iss.bits.fault
    rob.io.complete(p).bits.cause     := 1.U
  }

  // ---- CsrFile at ROB head / retire ----
  val nRetire = PopCount(VecInit(rob.io.commit.map(_.valid)).asUInt)
  csr.io.csr.cmd.valid := false.B
  csr.io.csr.cmd.bits.op       := CsrOp.Rw
  csr.io.csr.cmd.bits.imm      := false.B
  csr.io.csr.cmd.bits.addr     := 0.U
  csr.io.csr.cmd.bits.rs1      := 0.U
  csr.io.csr.cmd.bits.rs1_data := 0.U
  csr.io.mret.valid    := false.B
  csr.io.msip          := false.B
  csr.io.mtip          := false.B
  csr.io.meip          := false.B
  csr.io.time          := 0.U
  csr.io.retired       := nRetire =/= 0.U
  csr.io.retireCount   := nRetire
  csr.io.trap.exception := rob.io.trapValid
  csr.io.trap.interrupt := false.B
  csr.io.trap.cause     := rob.io.trapCause
  csr.io.trap.epc       := rob.io.trapPc
  csr.io.trap.tval      := 0.U

  val st = Wire(new CycleStatus)
  st := 0.U.asTypeOf(new CycleStatus)
  st.retired   := nRetire =/= 0.U
  st.trap_taken := rob.io.trapValid
  hpm.io.status := st
  csr.io.events := hpm.io.events

  io.recoveryBusy := recovery.io.busy
  io.lastPenalty  := recovery.io.lastPenalty
  io.penaltyValid := recovery.io.penaltyValid
  io.trapValid    := rob.io.trapValid
  io.mcycle       := csr.io.mcycle_value
  io.minstret     := csr.io.minstret_value
  io.handlerPc    := csr.io.trap.handler_pc
  io.irqValid     := csr.io.irq.valid

  for (i <- 0 until c.commitWidth) {
    val cm = rob.io.commit(i)
    prf.io.read(4 + i).addr := cm.bits.prd
    io.commitPc(i).valid    := cm.valid
    io.commitPc(i).bits     := cm.bits.pc
    io.commitTrace(i).valid      := cm.valid
    io.commitTrace(i).bits.pc    := cm.bits.pc
    io.commitTrace(i).bits.rd    := cm.bits.lrd
    io.commitTrace(i).bits.rdVal := Mux(cm.bits.lrd =/= 0.U, prf.io.read(4 + i).data, 0.U)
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
  core.io.hartId                  := 0.U
  core.io.active                  := io.active
  core.io.redirect.valid          := false.B
  core.io.redirect.target         := 0.U
  core.io.stall                   := false.B
  core.io.recoveryStart.valid     := false.B
  core.io.recoveryStart.bits.target := 0.U
  core.io.recoveryStart.bits.gh   := 0.U
  core.io.recoveryStart.bits.ras  := 0.U.asTypeOf(new RasSnapshot)
  core.io.recoveryStart.bits.youngerCount := 0.U
  core.io.recoveryUndoIn.foreach(_ := 0.U.asTypeOf(new UndoRecord))
  io.commitOk := core.io.commitOk
}
