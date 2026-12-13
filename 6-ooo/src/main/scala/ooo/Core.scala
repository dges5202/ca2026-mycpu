// SPDX-License-Identifier: MIT
package ooo

import chisel3._
import chisel3.util._
import ooo.commit.{RecoveryManager, Rob, RobComplete}
import ooo.common.{AgeTag, MicroOp, RasSnapshot, Redirect, UndoRecord}
import ooo.config.CoreConfig
import ooo.csr.{CsrFile, CsrOp, CycleStatus, HpmClassifier, Trap}
import ooo.exec.{Divider, IntAlu, IssueQueue, MulUnit, PhysicalRegFile, ReplayQueue}
import ooo.frontend.{Frontend, IdealICache}
import ooo.mem.{IdealDMem, Lsq}

/** Per-commit architectural store side-effect (Lab TrapRetire.mem shape). */
class CommitMemTrace extends Bundle {
  val addr  = UInt(32.W)
  val write = Bool()
  val bytes = UInt(3.W)
  val data  = UInt(32.W)
}

/** Per-commit architectural trace for co-sim (PC, insn, rf write, store). */
class CommitTrace extends Bundle {
  val pc    = UInt(32.W)
  val inst  = UInt(32.W)
  val rd    = UInt(5.W)
  val rdVal = UInt(32.W)
  val mem   = Valid(new CommitMemTrace)
}

/** Trap / interrupt record (instruction does not retire). Separate from commit slots. */
class TrapTrace extends Bundle {
  val pc         = UInt(32.W)
  val inst       = UInt(32.W)
  val nextPc     = UInt(32.W)
  val cause      = UInt(32.W)
  val tval       = UInt(32.W)
  val interrupt  = Bool()
}

/** OoO core: M2 FE/BP/rename + M3 ROB/CSR/trap + IntALU/IQ/PRF/LSQ/Mul/Div + load replay. */
class Core(
    val conf: CoreConfig = CoreConfig.RsdMatched,
    val imemWords: Option[Seq[BigInt]] = None,
    val imemBase: Option[BigInt] = None,
    val dmemInit: Option[(BigInt, Seq[Int])] = None,
    val dmemReadLatency: Int = 0
) extends Module {
  implicit val c: CoreConfig = conf

  val io = IO(new Bundle {
    val hartId         = Input(UInt(32.W))
    val active         = Input(Bool())
    val redirect       = Input(new Redirect)
    val stall          = Input(Bool())
    val msip           = Input(Bool())
    val mtip           = Input(Bool())
    val meip           = Input(Bool())
    val commitOk       = Output(Bool())
    val commitPc       = Output(Vec(c.commitWidth, Valid(UInt(32.W))))
    val commitTrace    = Output(Vec(c.commitWidth, Valid(new CommitTrace)))
    val trapTrace      = Output(Valid(new TrapTrace))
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
    val replayCountLoadMiss = Output(UInt(32.W))
  })

  val frontend = Module(new Frontend)
  val recovery = Module(new RecoveryManager)
  val rob      = Module(new Rob)
  val csr      = Module(new CsrFile(conf.resetPc.toLong))
  val hpm      = Module(new HpmClassifier)
  val prf      = Module(new PhysicalRegFile(readPorts = 4 + c.commitWidth, writePorts = 5, bypass = false))
  val iq       = Module(new IssueQueue(issuePorts = 2))
  val replayQ  = Module(new ReplayQueue)
  val alus     = Seq.fill(2)(Module(new IntAlu))
  val lsq      = Module(new Lsq)
  val mul      = Module(new MulUnit)
  val div      = Module(new Divider)
  val dmem     = dmemInit match {
    case Some((base, bytes)) =>
      Module(new IdealDMem(sizeBytes = 8192, baseAddr = base, initBytes = bytes, readLatencyCycles = dmemReadLatency))
    case None =>
      Module(new IdealDMem(sizeBytes = 8192, baseAddr = conf.resetPc, readLatencyCycles = dmemReadLatency))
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

  val takeExcTrap = Wire(Bool())
  val takeIrq     = Wire(Bool())
  val takeTrap    = takeExcTrap || takeIrq
  val mretRedir   = Wire(Bool())
  val mretTarget  = Wire(UInt(32.W))

  val feRedirect = Wire(new Redirect)
  feRedirect.valid := io.redirect.valid || recovery.io.redirect.valid || exMispValid || takeTrap || mretRedir
  feRedirect.target := MuxCase(
    exMispTarget,
    Seq(
      takeTrap                   -> csr.io.trap.handler_pc,
      mretRedir                  -> mretTarget,
      io.redirect.valid          -> io.redirect.target,
      recovery.io.redirect.valid -> recovery.io.redirect.target
    )
  )

  val loadMissFlush = Wire(Bool())
  val loadMissTag   = Wire(UInt(c.robTagBits.W))
  loadMissFlush := false.B
  loadMissTag   := 0.U

  val backStall =
    !rob.io.enqReady || !iq.io.enqReady || !lsq.io.sqReady || !lsq.io.lqReady ||
      exMispValid || takeTrap || mretRedir || replayQ.io.busy || loadMissFlush
  frontend.io.active   := io.active && !recovery.io.busy
  frontend.io.redirect := feRedirect
  frontend.io.stall    := io.stall || recovery.io.busy || backStall
  frontend.io.undo     := Mux(rob.io.walkBusy || rob.io.trapDrop, rob.io.undoOut, recovery.io.undoOut)
  frontend.io.commit   := rob.io.commit
  // Training deferred (D-073 / D-075).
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

  val dispReady =
    !recovery.io.busy && !exMispValid && !takeTrap && !mretRedir && !replayQ.io.busy && !loadMissFlush &&
      rob.io.enqReady && iq.io.enqReady && lsq.io.sqReady && lsq.io.lqReady

  for (i <- 0 until c.renameWidth) {
    val u = frontend.io.out(i)
    val isTrapUop = u.exception // ecall/ebreak / fetch fault
    val v = u.valid && dispReady
    rob.io.enq(i).valid          := v
    rob.io.enq(i).bits.pc        := u.pc
    rob.io.enq(i).bits.inst      := u.inst
    rob.io.enq(i).bits.lrd       := u.lrd
    rob.io.enq(i).bits.prd       := u.prd
    rob.io.enq(i).bits.stalePrd  := u.stalePrd
    rob.io.enq(i).bits.hasRd     := u.hasRd
    rob.io.enq(i).bits.serialize := u.serialize
    rob.io.enq(i).bits.exception := u.exception
    rob.io.enq(i).bits.cause     := u.cause

    val iqOp = Wire(new MicroOp)
    iqOp := u
    iqOp.robTag := rob.io.enqTags(i)
    // Replay steals IQ enq ports while draining (D-064).
    when(replayQ.io.busy) {
      iq.io.enq(i).valid := replayQ.io.deq(i).valid
      iq.io.enq(i).bits  := replayQ.io.deq(i).bits
    }.otherwise {
      iq.io.enq(i).valid := v && !isTrapUop
      iq.io.enq(i).bits  := iqOp
    }

    val isStore = u.inst(6, 0) === "b0100011".U
    lsq.io.storeEnq(i).valid := v && isStore && !isTrapUop
    lsq.io.storeEnq(i).bits  := rob.io.enqTags(i)

    prf.io.allocClear(i).valid := v && u.hasRd
    prf.io.allocClear(i).bits  := u.prd
  }
  replayQ.io.deqReady := replayQ.io.busy && iq.io.enqReady

  val misp0 = iq.io.issue(0).valid && !iq.io.issue(0).bits.serialize && alus(0).io.out.mispredict
  val misp1 = iq.io.issue(1).valid && !iq.io.issue(1).bits.serialize && alus(1).io.out.mispredict
  val use0  = misp0 && (!misp1 || AgeTag.isOlder(iq.io.issue(0).bits.robTag, iq.io.issue(1).bits.robTag, c.robTagBits))
  // Do not gate mispredict on takeTrap / takeIrq (combinational cycles). Priority is in feRedirect.
  exMispValid  := misp0 || misp1
  exMispTag    := Mux(use0, iq.io.issue(0).bits.robTag, iq.io.issue(1).bits.robTag)
  exMispTarget := Mux(use0, alus(0).io.out.target, alus(1).io.out.target)
  exMispGh     := Mux(use0, iq.io.issue(0).bits.ghSnap, iq.io.issue(1).bits.ghSnap)
  exMispRas    := Mux(use0, iq.io.issue(0).bits.rasSnap, iq.io.issue(1).bits.rasSnap)

  iq.io.readyMask  := prf.io.readyMask
  iq.io.robHeadTag := rob.io.headTag
  iq.io.divReady   := div.io.req.ready

  // Exception trap at ROB head (D-075)
  takeExcTrap := rob.io.trapValid
  // Interrupt when ROB is empty (instruction boundary) and IRQ pending
  takeIrq := csr.io.irq.valid && !rob.io.headValid && !recovery.io.busy

  rob.io.trapDrop := takeExcTrap

  val flushValid = recovery.io.redirect.valid || exMispValid || takeExcTrap || mretRedir
  val flushTag = MuxCase(
    0.U,
    Seq(
      recovery.io.redirect.valid -> 0.U,
      takeExcTrap                -> rob.io.trapTag,
      mretRedir                  -> Mux(
        iq.io.issue(0).valid && iq.io.issue(0).bits.isMret,
        iq.io.issue(0).bits.robTag,
        iq.io.issue(1).bits.robTag
      ),
      exMispValid                -> exMispTag
    )
  )
  // Load-miss does not flush IQ (non-issued younger stay); only LSQ/mul/div + ReplayQueue.
  iq.io.flushTag.valid  := flushValid || takeIrq
  iq.io.flushTag.bits   := Mux(takeIrq, rob.io.headTag, flushTag)
  rob.io.flushTag.valid := flushValid
  rob.io.flushTag.bits  := flushTag

  lsq.io.commit      := rob.io.commit
  lsq.io.flushTag.valid := flushValid || loadMissFlush
  lsq.io.flushTag.bits  := Mux(loadMissFlush, loadMissTag, flushTag)
  lsq.io.flushKeepSq := loadMissFlush
  dmem.io.read       <> lsq.io.dmemRead
  dmem.io.write      <> lsq.io.dmemWrite

  // Default PRF scoreboard extras / ROB rebusy (overridden on miss / replay deq)
  for (i <- 0 until 2) {
    prf.io.specSet(i).valid := false.B
    prf.io.specSet(i).bits  := 0.U
  }
  for (i <- 0 until prf.io.forceClear.length) {
    prf.io.forceClear(i).valid := false.B
    prf.io.forceClear(i).bits  := 0.U
  }
  for (i <- 0 until c.renameWidth) {
    rob.io.rebusy(i).valid := false.B
    rob.io.rebusy(i).bits  := 0.U
  }

  for (i <- 0 until rob.io.complete.length) {
    rob.io.complete(i).valid := false.B
    rob.io.complete(i).bits  := 0.U.asTypeOf(new RobComplete)
  }

  // Default CSR / mret idle; overridden when a serialize op issues.
  csr.io.csr.cmd.valid         := false.B
  csr.io.csr.cmd.bits.op       := CsrOp.Rw
  csr.io.csr.cmd.bits.imm      := false.B
  csr.io.csr.cmd.bits.addr     := 0.U
  csr.io.csr.cmd.bits.rs1      := 0.U
  csr.io.csr.cmd.bits.rs1_data := 0.U
  csr.io.mret.valid            := false.B
  mretRedir                    := false.B
  mretTarget                   := csr.io.mret.pc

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

    lsq.io.loadExec(p).valid         := iss.valid && isLoad && !iss.bits.serialize
    lsq.io.loadExec(p).bits.robTag   := iss.bits.robTag
    lsq.io.loadExec(p).bits.prd      := iss.bits.prd
    lsq.io.loadExec(p).bits.hasRd    := iss.bits.hasRd
    lsq.io.loadExec(p).bits.addr     := rs1Val + immI
    lsq.io.loadExec(p).bits.size     := funct3(1, 0)
    lsq.io.loadExec(p).bits.unsigned := funct3(2)

    lsq.io.storeExec(p).valid       := iss.valid && isStore && !iss.bits.serialize
    lsq.io.storeExec(p).bits.robTag := iss.bits.robTag
    lsq.io.storeExec(p).bits.addr   := rs1Val + immS
    lsq.io.storeExec(p).bits.data   := rs2Val
    lsq.io.storeExec(p).bits.size   := funct3(1, 0)

    val ser = iss.valid && iss.bits.serialize
    val doCsr = ser && iss.bits.isCsr
    val doMret = ser && iss.bits.isMret
    val doWfi = ser && iss.bits.isWfi
    val doFence = ser && iss.bits.isFence
    val doSerNop = doWfi || doFence // wfi without IRQ retires as nop (D-075)

    when(doCsr) {
      csr.io.csr.cmd.valid := true.B
      csr.io.csr.cmd.bits.op := MuxLookup(funct3(1, 0), CsrOp.Rw)(
        Seq(1.U -> CsrOp.Rw, 2.U -> CsrOp.Rs, 3.U -> CsrOp.Rc)
      )
      csr.io.csr.cmd.bits.imm      := funct3(2)
      csr.io.csr.cmd.bits.addr     := iss.bits.inst(31, 20)
      csr.io.csr.cmd.bits.rs1      := iss.bits.inst(19, 15)
      csr.io.csr.cmd.bits.rs1_data := rs1Val
    }
    when(doMret) {
      csr.io.mret.valid := true.B
      mretRedir         := true.B
      mretTarget        := csr.io.mret.pc
    }
    // WFI with pending wake: take interrupt instead of retiring (handled via takeIrq when ROB drains).
    // While WFI is at head it still completes as nop unless we convert to trap — keep nop (D-075).

    val csrIllegal = doCsr && csr.io.csr.illegal
    val aluLike =
      iss.valid && !isLoad && !iss.bits.isComplex && !ser
    val serComplete = ser && (doCsr || doMret || doSerNop)

    prf.io.write(p).en   := (aluLike && iss.bits.hasRd) || (doCsr && iss.bits.hasRd && !csrIllegal)
    prf.io.write(p).addr := iss.bits.prd
    prf.io.write(p).data := Mux(doCsr, csr.io.csr.rdata, alus(p).io.out.rdVal)

    rob.io.complete(p).valid          := aluLike || serComplete
    rob.io.complete(p).bits.robTag    := iss.bits.robTag
    rob.io.complete(p).bits.exception := csrIllegal || (aluLike && iss.bits.fault)
    rob.io.complete(p).bits.cause := Mux(
      csrIllegal,
      Trap.Illegal.U(5.W),
      Mux(iss.bits.fault, iss.bits.cause, 0.U)
    )
  }

  // ---- Speculative load wakeup + miss replay (D-064 / ADR-0004) ----
  // Push every non-serialize issue into ReplayQueue history.
  for (p <- 0 until 2) {
    val iss = iq.io.issue(p)
    replayQ.io.push(p).valid := iss.valid && !iss.bits.serialize
    replayQ.io.push(p).bits  := iss.bits
  }

  // Track load issue → assumed-hit cycle is RegNext (latency 1).
  val specPend   = RegInit(false.B)
  val specTag    = Reg(UInt(c.robTagBits.W))
  val specPrd    = Reg(UInt(c.prfIdxBits.W))
  val specHasRd  = RegInit(false.B)
  val loadIss0   = iq.io.issue(0).valid && iq.io.issue(0).bits.inst(6, 0) === "b0000011".U
  val loadIss1   = iq.io.issue(1).valid && iq.io.issue(1).bits.inst(6, 0) === "b0000011".U
  val loadIss    = loadIss0 || loadIss1
  val loadIssTag = Mux(loadIss0, iq.io.issue(0).bits.robTag, iq.io.issue(1).bits.robTag)
  val loadIssPrd = Mux(loadIss0, iq.io.issue(0).bits.prd, iq.io.issue(1).bits.prd)
  val loadIssRd  = Mux(loadIss0, iq.io.issue(0).bits.hasRd, iq.io.issue(1).bits.hasRd)

  when(loadIss && !specPend && !replayQ.io.busy) {
    specPend  := true.B
    specTag   := loadIssTag
    specPrd   := loadIssPrd
    specHasRd := loadIssRd
  }

  val specHitCycle = specPend
  // Compare against loadResp only for hit/miss detect — do not feed flushTag from this
  // combinationally (LSQ loadResp depends on flushTag → cycle).
  val loadHitNow =
    lsq.io.loadResp.valid && lsq.io.loadResp.bits.robTag === specTag
  val loadMissDetect = specHitCycle && !loadHitNow && !flushValid
  val missTagHold    = RegEnable(specTag, loadMissDetect)
  val missPrdHold    = RegEnable(specPrd, loadMissDetect)
  val missHasRdHold  = RegEnable(specHasRd, loadMissDetect)
  val loadMissPulse  = RegNext(loadMissDetect, false.B)

  when(specHitCycle) {
    when(loadHitNow || loadMissDetect) {
      specPend := false.B
    }
  }

  // Speculative ready at assumed-hit cycle; cleared on registered miss pulse.
  prf.io.specSet(0).valid := specHitCycle && specHasRd && !loadMissDetect
  prf.io.specSet(0).bits  := specPrd
  when(loadMissPulse && missHasRdHold) {
    prf.io.forceClear(0).valid := true.B
    prf.io.forceClear(0).bits  := missPrdHold
  }

  loadMissFlush := loadMissPulse
  loadMissTag   := missTagHold
  replayQ.io.missValid := loadMissPulse
  replayQ.io.missTag   := missTagHold

  val replayCount = RegInit(0.U(32.W))
  when(loadMissPulse) {
    replayCount := replayCount + replayQ.io.replayFireCount
  }
  io.replayCountLoadMiss := replayCount

  // While draining replay: rebusy ROB tags and clear their PRF ready.
  for (i <- 0 until c.renameWidth) {
    when(replayQ.io.deq(i).valid && replayQ.io.deqReady) {
      rob.io.rebusy(i).valid := true.B
      rob.io.rebusy(i).bits  := replayQ.io.deq(i).bits.robTag
      when(replayQ.io.deq(i).bits.hasRd) {
        prf.io.forceClear(i + 2).valid := true.B
        prf.io.forceClear(i + 2).bits  := replayQ.io.deq(i).bits.prd
      }
    }
  }

  // Load completion -> PRF writeback + ROB complete
  prf.io.write(2).en   := lsq.io.loadResp.valid && lsq.io.loadResp.bits.hasRd
  prf.io.write(2).addr := lsq.io.loadResp.bits.prd
  prf.io.write(2).data := lsq.io.loadResp.bits.data

  rob.io.complete(2).valid          := lsq.io.loadResp.valid
  rob.io.complete(2).bits.robTag    := lsq.io.loadResp.bits.robTag
  rob.io.complete(2).bits.exception := false.B
  rob.io.complete(2).bits.cause     := 0.U

  val iss0 = iq.io.issue(0)
  val pipeFlush = Wire(Valid(UInt(c.robTagBits.W)))
  pipeFlush.valid := flushValid || loadMissFlush
  pipeFlush.bits  := Mux(loadMissFlush, loadMissTag, flushTag)

  mul.io.in.valid          := iss0.valid && iss0.bits.isComplex && !iss0.bits.isDivOp
  mul.io.in.bits.robTag    := iss0.bits.robTag
  mul.io.in.bits.prd       := iss0.bits.prd
  mul.io.in.bits.hasRd     := iss0.bits.hasRd
  mul.io.in.bits.op        := iss0.bits.inst(13, 12)
  mul.io.in.bits.a         := prf.io.read(0).data
  mul.io.in.bits.b         := prf.io.read(1).data
  mul.io.flushTag          := pipeFlush
  prf.io.write(3).en       := mul.io.out.valid && mul.io.out.bits.hasRd
  prf.io.write(3).addr     := mul.io.out.bits.prd
  prf.io.write(3).data     := mul.io.out.bits.data
  rob.io.complete(3).valid          := mul.io.out.valid
  rob.io.complete(3).bits.robTag    := mul.io.out.bits.robTag
  rob.io.complete(3).bits.exception := false.B
  rob.io.complete(3).bits.cause     := 0.U

  div.io.req.valid         := iss0.valid && iss0.bits.isDivOp
  div.io.req.bits.robTag   := iss0.bits.robTag
  div.io.req.bits.prd      := iss0.bits.prd
  div.io.req.bits.hasRd    := iss0.bits.hasRd
  div.io.req.bits.op       := iss0.bits.inst(13, 12)
  div.io.req.bits.a        := prf.io.read(0).data
  div.io.req.bits.b        := prf.io.read(1).data
  div.io.flushTag          := pipeFlush
  prf.io.write(4).en       := div.io.resp.valid && div.io.resp.bits.hasRd
  prf.io.write(4).addr     := div.io.resp.bits.prd
  prf.io.write(4).data     := div.io.resp.bits.data
  rob.io.complete(4).valid          := div.io.resp.valid
  rob.io.complete(4).bits.robTag    := div.io.resp.bits.robTag
  rob.io.complete(4).bits.exception := false.B
  rob.io.complete(4).bits.cause     := 0.U

  // ---- CsrFile trap / retire / IRQ lines ----
  val nRetire = PopCount(VecInit(rob.io.commit.map(_.valid)).asUInt)
  csr.io.msip        := io.msip
  csr.io.mtip        := io.mtip
  csr.io.meip        := io.meip
  csr.io.time        := 0.U
  csr.io.retired     := nRetire =/= 0.U && !takeTrap
  csr.io.retireCount := Mux(takeTrap, 0.U, nRetire)
  // IRQ epc = PC after last commit (instruction boundary with empty ROB).
  val lastCommitPc = RegInit(conf.resetPc.U(32.W))
  when(rob.io.commit(0).valid) {
    lastCommitPc := rob.io.commit(0).bits.pc + 4.U
  }.elsewhen(rob.io.commit(1).valid) {
    lastCommitPc := rob.io.commit(1).bits.pc + 4.U
  }

  csr.io.trap.exception := takeExcTrap
  csr.io.trap.interrupt := takeIrq
  csr.io.trap.cause     := Mux(takeIrq, csr.io.irq.cause, rob.io.trapCause)
  csr.io.trap.epc       := Mux(takeIrq, lastCommitPc, rob.io.trapPc)
  csr.io.trap.tval      := 0.U

  val st = Wire(new CycleStatus)
  st := 0.U.asTypeOf(new CycleStatus)
  st.retired    := nRetire =/= 0.U && !takeTrap
  st.trap_taken := takeTrap
  hpm.io.status := st
  csr.io.events := hpm.io.events

  io.recoveryBusy := recovery.io.busy
  io.lastPenalty  := recovery.io.lastPenalty
  io.penaltyValid := recovery.io.penaltyValid
  io.trapValid    := takeTrap
  io.mcycle       := csr.io.mcycle_value
  io.minstret     := csr.io.minstret_value
  io.handlerPc    := csr.io.trap.handler_pc
  io.irqValid     := csr.io.irq.valid

  for (i <- 0 until c.commitWidth) {
    val cm = rob.io.commit(i)
    val st = lsq.io.commitStore(i)
    prf.io.read(4 + i).addr := cm.bits.prd
    io.commitPc(i).valid    := cm.valid
    io.commitPc(i).bits     := cm.bits.pc
    io.commitTrace(i).valid      := cm.valid
    io.commitTrace(i).bits.pc    := cm.bits.pc
    io.commitTrace(i).bits.inst  := cm.bits.inst
    io.commitTrace(i).bits.rd    := cm.bits.lrd
    io.commitTrace(i).bits.rdVal := Mux(cm.bits.lrd =/= 0.U, prf.io.read(4 + i).data, 0.U)
    io.commitTrace(i).bits.mem.valid      := st.valid
    io.commitTrace(i).bits.mem.bits.addr  := st.bits.addr
    io.commitTrace(i).bits.mem.bits.write := true.B
    io.commitTrace(i).bits.mem.bits.bytes := st.bits.bytes
    io.commitTrace(i).bits.mem.bits.data  := st.bits.data
  }
  io.commitOk := rob.io.commit.map(_.valid).reduce(_ || _)

  // Trap does not retire: separate Valid beside commit slots (Lab TrapRetire.trap).
  io.trapTrace.valid           := takeTrap
  io.trapTrace.bits.pc         := Mux(takeIrq, lastCommitPc, rob.io.trapPc)
  io.trapTrace.bits.inst       := Mux(takeIrq, 0.U, rob.io.trapInst)
  io.trapTrace.bits.nextPc     := csr.io.trap.handler_pc
  io.trapTrace.bits.cause := Mux(takeIrq, csr.io.irq.mcause, rob.io.trapCause.pad(32))
  io.trapTrace.bits.tval       := 0.U
  io.trapTrace.bits.interrupt  := takeIrq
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
  core.io.msip                    := false.B
  core.io.mtip                    := false.B
  core.io.meip                    := false.B
  core.io.recoveryStart.valid     := false.B
  core.io.recoveryStart.bits.target := 0.U
  core.io.recoveryStart.bits.gh   := 0.U
  core.io.recoveryStart.bits.ras  := 0.U.asTypeOf(new RasSnapshot)
  core.io.recoveryStart.bits.youngerCount := 0.U
  core.io.recoveryUndoIn.foreach(_ := 0.U.asTypeOf(new UndoRecord))
  io.commitOk := core.io.commitOk
}
