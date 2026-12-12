// SPDX-License-Identifier: MIT
package ooo

import chisel3._
import chisel3.util._
import ooo.commit.{RecoveryManager, Rob, RobComplete}
import ooo.common.{AgeTag, MicroOp, RasSnapshot, Redirect, UndoRecord}
import ooo.config.CoreConfig
import ooo.csr.{CsrCommand, CsrFile, CsrOp, CycleStatus, HpmClassifier}
import ooo.exec.{Divider, IntAlu, IssueQueue, MulUnit, PhysicalRegFile}
import ooo.frontend.{Frontend, IdealICache}
import ooo.mem.{IdealDMem, Lsq}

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
    val imemBase: Option[BigInt] = None,
    val dmemInit: Option[(BigInt, Seq[Int])] = None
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
  val prf      = Module(new PhysicalRegFile(readPorts = 4 + c.commitWidth, writePorts = 5, bypass = false))  // 0,1: ALU; 2: load; 3: mul; 4: div
  val iq       = Module(new IssueQueue(issuePorts = 2))
  val alus     = Seq.fill(2)(Module(new IntAlu))
  val lsq      = Module(new Lsq)
  val mul      = Module(new MulUnit)
  val div      = Module(new Divider)
  val dmem     = dmemInit match {
    case Some((base, bytes)) => Module(new IdealDMem(sizeBytes = 8192, baseAddr = base, initBytes = bytes))
    case None                => Module(new IdealDMem(sizeBytes = 8192, baseAddr = conf.resetPc))
  }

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
  val exMispRas    = Wire(new RasSnapshot)

  val feRedirect = Wire(new Redirect)
  feRedirect.valid  := io.redirect.valid || recovery.io.redirect.valid || exMispValid
  feRedirect.target := MuxCase(
    exMispTarget,
    Seq(
      io.redirect.valid          -> io.redirect.target,
      recovery.io.redirect.valid -> recovery.io.redirect.target
    )
  )

  val backStall = !rob.io.enqReady || !iq.io.enqReady || !lsq.io.sqReady || !lsq.io.lqReady || exMispValid
  frontend.io.active   := io.active && !recovery.io.busy
  frontend.io.redirect := feRedirect
  frontend.io.stall    := io.stall || recovery.io.busy || backStall
  frontend.io.undo     := Mux(rob.io.walkBusy, rob.io.undoOut, recovery.io.undoOut)
  frontend.io.commit   := rob.io.commit
  // Training deferred (D-073); keep update ports tied off.
  frontend.io.bpUpdValid   := false.B
  frontend.io.bpUpdPc      := 0.U
  frontend.io.bpUpdTarget  := 0.U
  frontend.io.bpUpdTaken   := false.B
  frontend.io.bpUpdIsCond  := false.B
  frontend.io.bpUpdPhtIdx  := 0.U
  frontend.io.bpUpdPhtPrev := 0.U
  frontend.io.ghRestore.valid := recovery.io.ghRestore.valid || exMispValid
  frontend.io.ghRestore.bits  := Mux(recovery.io.ghRestore.valid, recovery.io.ghRestore.bits, exMispGh)
  frontend.io.rasRestore.valid := recovery.io.rasRestore.valid || exMispValid
  frontend.io.rasRestore.bits  := Mux(recovery.io.rasRestore.valid, recovery.io.rasRestore.bits, exMispRas)

  val dispReady = !recovery.io.busy && !exMispValid && rob.io.enqReady && iq.io.enqReady && lsq.io.sqReady && lsq.io.lqReady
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

    val isStore = u.inst(6, 0) === "b0100011".U
    lsq.io.storeEnq(i).valid := v && isStore
    lsq.io.storeEnq(i).bits  := rob.io.enqTags(i)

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
  exMispRas    := Mux(use0, iq.io.issue(0).bits.rasSnap, iq.io.issue(1).bits.rasSnap)

  iq.io.readyMask      := prf.io.readyMask
  iq.io.flushTag.valid := recovery.io.redirect.valid || exMispValid
  iq.io.flushTag.bits  := Mux(recovery.io.redirect.valid, 0.U, exMispTag)

  rob.io.flushTag.valid := recovery.io.redirect.valid || exMispValid
  rob.io.flushTag.bits  := Mux(recovery.io.redirect.valid, 0.U, exMispTag)

  lsq.io.commit   := rob.io.commit
  lsq.io.flushTag := rob.io.flushTag
  dmem.io.read    <> lsq.io.dmemRead
  dmem.io.write   <> lsq.io.dmemWrite

  for (i <- 0 until rob.io.complete.length) {
    rob.io.complete(i).valid := false.B
    rob.io.complete(i).bits  := 0.U.asTypeOf(new RobComplete)
  }

  for (p <- 0 until 2) {
    val iss    = iq.io.issue(p)
    val opc    = iss.bits.inst(6, 0)
    val funct3 = iss.bits.inst(14, 12)
    val isLoad  = opc === "b0000011".U
    val isStore = opc === "b0100011".U
    val immI    = Cat(Fill(20, iss.bits.inst(31)), iss.bits.inst(31, 20))
    val immS    = Cat(Fill(20, iss.bits.inst(31)), iss.bits.inst(31, 25), iss.bits.inst(11, 7))

    prf.io.read(2 * p).addr     := iss.bits.prs1
    prf.io.read(2 * p + 1).addr := iss.bits.prs2
    val rs1Val = prf.io.read(2 * p).data
    val rs2Val = prf.io.read(2 * p + 1).data

    alus(p).io.pc         := iss.bits.pc
    alus(p).io.inst       := iss.bits.inst
    alus(p).io.rs1Val     := rs1Val
    alus(p).io.rs2Val     := rs2Val
    alus(p).io.predTaken  := iss.bits.predTaken
    alus(p).io.predTarget := iss.bits.predTarget

    lsq.io.loadExec(p).valid         := iss.valid && isLoad
    lsq.io.loadExec(p).bits.robTag   := iss.bits.robTag
    lsq.io.loadExec(p).bits.prd      := iss.bits.prd
    lsq.io.loadExec(p).bits.hasRd    := iss.bits.hasRd
    lsq.io.loadExec(p).bits.addr     := rs1Val + immI
    lsq.io.loadExec(p).bits.size     := funct3(1, 0)
    lsq.io.loadExec(p).bits.unsigned := funct3(2)

    lsq.io.storeExec(p).valid       := iss.valid && isStore
    lsq.io.storeExec(p).bits.robTag := iss.bits.robTag
    lsq.io.storeExec(p).bits.addr   := rs1Val + immS
    lsq.io.storeExec(p).bits.data   := rs2Val
    lsq.io.storeExec(p).bits.size   := funct3(1, 0)

    // Complex (RV32M) results come from MulUnit, not the ALU (issue port 0 only).
    prf.io.write(p).en   := iss.valid && iss.bits.hasRd && !isLoad && !iss.bits.isComplex
    prf.io.write(p).addr := iss.bits.prd
    prf.io.write(p).data := alus(p).io.out.rdVal

    rob.io.complete(p).valid          := iss.valid && !isLoad && !iss.bits.isComplex
    rob.io.complete(p).bits.robTag    := iss.bits.robTag
    rob.io.complete(p).bits.exception := iss.bits.fault
    rob.io.complete(p).bits.cause     := 1.U
  }

  // Load completion -> PRF writeback + ROB complete
  prf.io.write(2).en   := lsq.io.loadResp.valid && lsq.io.loadResp.bits.hasRd
  prf.io.write(2).addr := lsq.io.loadResp.bits.prd
  prf.io.write(2).data := lsq.io.loadResp.bits.data

  rob.io.complete(2).valid          := lsq.io.loadResp.valid
  rob.io.complete(2).bits.robTag    := lsq.io.loadResp.bits.robTag
  rob.io.complete(2).bits.exception := false.B
  rob.io.complete(2).bits.cause     := 0.U

  // RV32M multiplier: issue port 0 only; result to PRF write port 3 and ROB complete slot 3
  val iss0 = iq.io.issue(0)
  mul.io.in.valid          := iss0.valid && iss0.bits.isComplex && !iss0.bits.isDivOp
  mul.io.in.bits.robTag    := iss0.bits.robTag
  mul.io.in.bits.prd       := iss0.bits.prd
  mul.io.in.bits.hasRd     := iss0.bits.hasRd
  mul.io.in.bits.op        := iss0.bits.inst(13, 12)
  mul.io.in.bits.a         := prf.io.read(0).data
  mul.io.in.bits.b         := prf.io.read(1).data
  mul.io.flushTag          := rob.io.flushTag
  prf.io.write(3).en       := mul.io.out.valid && mul.io.out.bits.hasRd
  prf.io.write(3).addr     := mul.io.out.bits.prd
  prf.io.write(3).data     := mul.io.out.bits.data
  rob.io.complete(3).valid          := mul.io.out.valid
  rob.io.complete(3).bits.robTag    := mul.io.out.bits.robTag
  rob.io.complete(3).bits.exception := false.B
  rob.io.complete(3).bits.cause     := 0.U

  // RV32M div/rem: early-termination divider (D-059), writeback on PRF write port 4 and ROB slot 4 (D-061)
  iq.io.divReady           := div.io.req.ready
  div.io.req.valid         := iss0.valid && iss0.bits.isDivOp
  div.io.req.bits.robTag   := iss0.bits.robTag
  div.io.req.bits.prd      := iss0.bits.prd
  div.io.req.bits.hasRd    := iss0.bits.hasRd
  div.io.req.bits.op       := iss0.bits.inst(13, 12)
  div.io.req.bits.a        := prf.io.read(0).data
  div.io.req.bits.b        := prf.io.read(1).data
  div.io.flushTag          := rob.io.flushTag
  prf.io.write(4).en       := div.io.resp.valid && div.io.resp.bits.hasRd
  prf.io.write(4).addr     := div.io.resp.bits.prd
  prf.io.write(4).data     := div.io.resp.bits.data
  rob.io.complete(4).valid          := div.io.resp.valid
  rob.io.complete(4).bits.robTag    := div.io.resp.bits.robTag
  rob.io.complete(4).bits.exception := false.B
  rob.io.complete(4).bits.cause     := 0.U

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
