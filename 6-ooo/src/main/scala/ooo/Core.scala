// SPDX-License-Identifier: MIT
package ooo

import chisel3._
import chisel3.util._
import ooo.commit.{RecoveryManager, Rob, RobComplete}
import ooo.common.{AgeTag, MicroOp, RasSnapshot, Redirect, UndoRecord}
import ooo.config.CoreConfig
import ooo.csr.{CsrFile, CsrOp, CycleStatus, HpmClassifier, Trap}
import ooo.exec.{Divider, IntAlu, IssueQueue, MulUnit, PhysicalRegFile, PrfReadPort, ReplayQueue, StageHit, WakeLatency}
import ooo.frontend.{Frontend, IdealICache}
import ooo.mem.{IdealDMem, Lsq, LsqViolation}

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

/** OoO core: M2 FE/BP/rename + M3 ROB/CSR/trap + IntALU/IQ/PRF/LSQ/Mul/Div + load replay
  * + memory ordering violation recovery with an RSD-style dependence predictor (M5).
  */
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
    val violationCount      = Output(UInt(32.W))
    /** Test visibility: a flush squashed a live uop in this stage (bits in `StageHit`). */
    val flushHit            = Output(UInt(StageHit.n.W))
  })

  val frontend = Module(new Frontend)
  val recovery = Module(new RecoveryManager)
  val rob      = Module(new Rob)
  val csr      = Module(new CsrFile(conf.resetPc.toLong))
  val hpm      = Module(new HpmClassifier)
  val prf      = Module(new PhysicalRegFile(readPorts = 4 + c.commitWidth, writePorts = 5, bypass = false, wakePorts = 5))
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

  // Mispredict being acted on this cycle: computed in EX, reported from WB, recovered in the cycle
  // after WB (RSD `IntegerRegisterWriteStage` -> `RecoveryManager` PHASE_RECOVER_0).
  val exMispValid  = RegInit(false.B)
  val exMispTag    = Reg(UInt(c.robTagBits.W))
  val exMispTarget = Reg(UInt(32.W))
  val exMispGh     = Reg(UInt(c.historyBits.W))
  val exMispRas    = Reg(new RasSnapshot)

  // Back-end stages of the two issue ports: SC (select) -> IS -> RR -> EX, then by class
  // int WB; mem MT, MA, WB; complex EX2, EX3, WB (D-016, RSD *BackEnd).
  val isV  = RegInit(VecInit(Seq.fill(2)(false.B)))
  val isU  = Reg(Vec(2, new MicroOp))
  val rrV  = RegInit(VecInit(Seq.fill(2)(false.B)))
  val rrU  = Reg(Vec(2, new MicroOp))
  val exV  = RegInit(VecInit(Seq.fill(2)(false.B)))
  val exU  = Reg(Vec(2, new MicroOp))
  val exA  = Reg(Vec(2, UInt(32.W)))
  val exB  = Reg(Vec(2, UInt(32.W)))
  val exOk = Reg(Vec(2, Bool())) // both operands hold real data; otherwise the uop is replayed

  val flushValid  = Wire(Bool())
  val flushTag    = Wire(UInt(c.robTagBits.W))
  val takeExcTrap = Wire(Bool())
  val takeIrq     = Wire(Bool())
  val takeTrap    = takeExcTrap || takeIrq
  val mretRedir   = Wire(Bool())
  val mretTarget  = Wire(UInt(32.W))

  // Squash test for a uop in a pipeline stage: strictly younger than this cycle's flush point.
  def killed(tag: UInt): Bool = flushValid && AgeTag.isOlder(flushTag, tag, c.robTagBits)

  // Ordering violation (D-015): found in MT, carried through MA and WB, acted on in the cycle after WB
  // (RSD reports it from MemoryRegisterWriteStage and recovers in the next cycle) by re-fetching
  // from the violating load. An older mispredict / trap / mret in that cycle wins (it kills the load).
  val violMaV   = RegNext(lsq.io.violation.valid && !killed(lsq.io.violation.bits.robTag), false.B)
  val violMa    = RegNext(lsq.io.violation.bits)
  val violWbV   = RegNext(violMaV && !killed(violMa.robTag), false.B)
  val violWb    = RegNext(violMa)
  val violReg   = RegNext(violWbV && !killed(violWb.robTag), false.B)
  val violInfo  = RegNext(violWb)
  val violValid =
    violReg && !io.redirect.valid && !recovery.io.redirect.valid && !takeTrap && !mretRedir &&
      !(exMispValid && AgeTag.isOlder(exMispTag, violInfo.robTag, c.robTagBits))
  val violFlushTag = violInfo.robTag - 1.U // squash the load itself and everything younger

  val feRedirect = Wire(new Redirect)
  feRedirect.valid :=
    io.redirect.valid || recovery.io.redirect.valid || exMispValid || violValid || takeTrap || mretRedir
  feRedirect.target := MuxCase(
    exMispTarget,
    Seq(
      takeTrap                   -> csr.io.trap.handler_pc,
      mretRedir                  -> mretTarget,
      io.redirect.valid          -> io.redirect.target,
      recovery.io.redirect.valid -> recovery.io.redirect.target,
      violValid                  -> violInfo.pc
    )
  )

  val backStall =
    !rob.io.enqReady || !iq.io.enqReady || !lsq.io.sqReady || !lsq.io.lqReady ||
      exMispValid || violValid || takeTrap || mretRedir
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
  frontend.io.ghRestore.valid := recovery.io.ghRestore.valid || exMispValid || violValid
  frontend.io.ghRestore.bits := Mux(
    recovery.io.ghRestore.valid,
    recovery.io.ghRestore.bits,
    Mux(violValid, violInfo.ghSnap, exMispGh)
  )
  frontend.io.rasRestore.valid := recovery.io.rasRestore.valid || exMispValid || violValid
  frontend.io.rasRestore.bits := Mux(
    recovery.io.rasRestore.valid,
    recovery.io.rasRestore.bits,
    Mux(violValid, violInfo.rasSnap, exMispRas)
  )

  val dispReady =
    !recovery.io.busy && !exMispValid && !violValid && !takeTrap && !mretRedir &&
      rob.io.enqReady && iq.io.enqReady && lsq.io.sqReady && lsq.io.lqReady

  // Memory dependence predictor (RSD MemoryDependencyPredictor): one sticky bit per PC[11:2],
  // set on a violation, cleared only by reset. A predicted load waits for all older store addresses.
  val mdpIdxBits = log2Ceil(c.mdpEntries)
  def mdpIdx(pc: UInt): UInt = pc(mdpIdxBits + 1, 2)
  val mdp = RegInit(VecInit(Seq.fill(c.mdpEntries)(false.B)))
  when(violReg) {
    mdp(mdpIdx(violInfo.pc)) := true.B
  }
  val violCount = RegInit(0.U(32.W))
  when(violValid) {
    violCount := violCount + 1.U
  }
  io.violationCount := violCount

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
    iqOp.mdpWait := mdp(mdpIdx(u.pc))
    iq.io.enq(i).valid := v && !isTrapUop
    iq.io.enq(i).bits  := iqOp

    val isStore = u.inst(6, 0) === "b0100011".U
    val isLoad  = u.inst(6, 0) === "b0000011".U
    lsq.io.storeEnq(i).valid := v && isStore && !isTrapUop
    lsq.io.storeEnq(i).bits  := rob.io.enqTags(i)
    lsq.io.loadEnq(i).valid  := v && isLoad && !isTrapUop
    lsq.io.loadEnq(i).bits   := rob.io.enqTags(i)

    prf.io.allocClear(i).valid := v && u.hasRd
    prf.io.allocClear(i).bits  := u.prd
  }
  iq.io.readyMask  := prf.io.readyMask
  iq.io.robHeadTag := rob.io.headTag

  // Exception trap at ROB head (D-075)
  takeExcTrap := rob.io.trapValid
  // Interrupt when ROB is empty (instruction boundary) and IRQ pending
  takeIrq := csr.io.irq.valid && !rob.io.headValid && !recovery.io.busy

  rob.io.trapDrop := takeExcTrap

  flushValid := recovery.io.redirect.valid || exMispValid || violValid || takeExcTrap || mretRedir
  flushTag := MuxCase(
    0.U,
    Seq(
      recovery.io.redirect.valid -> 0.U,
      takeExcTrap                -> rob.io.trapTag,
      mretRedir                  -> Mux(
        exV(0) && exU(0).isMret,
        exU(0).robTag,
        exU(1).robTag
      ),
      violValid                  -> violFlushTag,
      exMispValid                -> exMispTag
    )
  )
  iq.io.flushTag.valid  := flushValid || takeIrq
  iq.io.flushTag.bits   := Mux(takeIrq, rob.io.headTag, flushTag)
  rob.io.flushTag.valid := flushValid
  rob.io.flushTag.bits  := flushTag

  lsq.io.commit         := rob.io.commit
  lsq.io.flushTag.valid := flushValid
  lsq.io.flushTag.bits  := flushTag
  dmem.io.read       <> lsq.io.dmemRead
  dmem.io.write      <> lsq.io.dmemWrite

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

  def isLoadOp(u: MicroOp): Bool  = u.inst(6, 0) === "b0000011".U
  def isStoreOp(u: MicroOp): Bool = u.inst(6, 0) === "b0100011".U
  def anyOf(f: Int => Bool): Bool = (0 until 2).map(f).reduce(_ || _)

  // ==== SC: select. The replay queue has priority over the IQ (RSD `replay` overrides IS). ====
  iq.io.issueBlock := replayQ.io.popFire || replayQ.io.almostFull
  for (p <- 0 until 2) {
    val scV = Mux(replayQ.io.popFire, replayQ.io.pop(p).valid, iq.io.issue(p).valid)
    val scU = Mux(replayQ.io.popFire, replayQ.io.pop(p).bits, iq.io.issue(p).bits)
    // ==== IS, RR ====
    isV(p) := scV && !killed(scU.robTag)
    isU(p) := scU
    rrV(p) := isV(p) && !killed(isU(p).robTag)
    rrU(p) := isU(p)
  }

  // ---- Wakeup by known latency, from the IQ select (replayed uops woke their dependents before) ----
  // Delay a wakeup so that a dependent can be selected `latency` cycles after its producer.
  def wakeAfter(latency: Int, valid: Bool, u: MicroOp): Valid[UInt] = {
    var v   = valid && u.hasRd
    var prd = u.prd
    var tag = u.robTag
    for (_ <- 1 until latency) {
      v = RegNext(v && !killed(tag), false.B)
      prd = RegNext(prd)
      tag = RegNext(tag)
    }
    val w = Wire(Valid(UInt(c.prfIdxBits.W)))
    w.valid := v
    w.bits  := prd
    w
  }
  for (p <- 0 until 2) {
    val u = iq.io.issue(p)
    val isInt = u.valid && !u.bits.isComplex && !isLoadOp(u.bits) && !isStoreOp(u.bits)
    prf.io.wake(p) := wakeAfter(WakeLatency.Alu, isInt, u.bits)
  }
  // One load per cycle is woken as if it hits (port 0 first). Others, and loads that the dependence
  // predictor holds, wake their dependents when the data returns.
  val ldTrack = VecInit(iq.io.issue.map(u => u.valid && isLoadOp(u.bits) && !u.bits.mdpWait))
  prf.io.wake(2) := wakeAfter(
    WakeLatency.Mem,
    ldTrack.asUInt.orR,
    Mux(ldTrack(0), iq.io.issue(0).bits, iq.io.issue(1).bits)
  )
  val iss0 = iq.io.issue(0)
  prf.io.wake(3) := wakeAfter(
    WakeLatency.Complex,
    iss0.valid && iss0.bits.isComplex && !iss0.bits.isDivOp,
    iss0.bits
  )
  val ldResp = lsq.io.loadResp
  prf.io.wake(4).valid := ldResp.valid && ldResp.bits.hasRd
  prf.io.wake(4).bits  := ldResp.bits.prd

  val recV     = RegInit(VecInit(Seq.fill(2)(false.B))) // uops with an invalid operand, after EX
  val recU     = Reg(Vec(2, new MicroOp))
  val wbV      = RegInit(VecInit(Seq.fill(2)(false.B)))
  val wbU      = Reg(Vec(2, new MicroOp))
  val wbWen    = Reg(Vec(2, Bool()))
  val wbData   = Reg(Vec(2, UInt(32.W)))
  val wbExc    = Reg(Vec(2, Bool()))
  val wbCause  = Reg(Vec(2, UInt(5.W)))
  val wbMisp   = Reg(Vec(2, Bool()))
  val wbTarget = Reg(Vec(2, UInt(32.W)))
  val mtLdV    = RegInit(VecInit(Seq.fill(2)(false.B))) // loads in MT, to detect a miss
  val mtLdU    = Reg(Vec(2, new MicroOp))
  val exWen    = Wire(Vec(2, Bool()))
  val exData   = Wire(Vec(2, UInt(32.W)))

  for (p <- 0 until 2) {
    // ==== EX ====
    val u       = exU(p)
    val go      = exV(p) && exOk(p)
    val funct3  = u.inst(14, 12)
    val isLoad  = isLoadOp(u)
    val isStore = isStoreOp(u)
    val immI    = Cat(Fill(20, u.inst(31)), u.inst(31, 20))
    val immS    = Cat(Fill(20, u.inst(31)), u.inst(31, 25), u.inst(11, 7))

    alus(p).io.pc         := u.pc
    alus(p).io.inst       := u.inst
    alus(p).io.rs1Val     := exA(p)
    alus(p).io.rs2Val     := exB(p)
    alus(p).io.predTaken  := u.predTaken
    alus(p).io.predTarget := u.predTarget

    lsq.io.loadExec(p).valid         := go && isLoad
    lsq.io.loadExec(p).bits.robTag   := u.robTag
    lsq.io.loadExec(p).bits.prd      := u.prd
    lsq.io.loadExec(p).bits.hasRd    := u.hasRd
    lsq.io.loadExec(p).bits.addr     := exA(p) + immI
    lsq.io.loadExec(p).bits.size     := funct3(1, 0)
    lsq.io.loadExec(p).bits.unsigned := funct3(2)
    lsq.io.loadExec(p).bits.mdpWait  := u.mdpWait
    lsq.io.loadExec(p).bits.pc       := u.pc
    lsq.io.loadExec(p).bits.ghSnap   := u.ghSnap
    lsq.io.loadExec(p).bits.rasSnap  := u.rasSnap

    lsq.io.storeExec(p).valid       := go && isStore
    lsq.io.storeExec(p).bits.robTag := u.robTag
    lsq.io.storeExec(p).bits.addr   := exA(p) + immS
    lsq.io.storeExec(p).bits.data   := exB(p)
    lsq.io.storeExec(p).bits.size   := funct3(1, 0)

    // Serialize ops were selected at the ROB head, so nothing older can flush or poison them.
    val ser    = exV(p) && u.serialize
    val doCsr  = ser && u.isCsr
    val doMret = ser && u.isMret
    val serNop = ser && (u.isWfi || u.isFence) // wfi without IRQ retires as nop (D-075)
    assert(!(ser && !exOk(p)), "a serialize op read an invalid operand")

    when(doCsr) {
      csr.io.csr.cmd.valid := true.B
      csr.io.csr.cmd.bits.op := MuxLookup(funct3(1, 0), CsrOp.Rw)(
        Seq(1.U -> CsrOp.Rw, 2.U -> CsrOp.Rs, 3.U -> CsrOp.Rc)
      )
      csr.io.csr.cmd.bits.imm      := funct3(2)
      csr.io.csr.cmd.bits.addr     := u.inst(31, 20)
      csr.io.csr.cmd.bits.rs1      := u.inst(19, 15)
      csr.io.csr.cmd.bits.rs1_data := exA(p)
    }
    when(doMret) {
      csr.io.mret.valid := true.B
      mretRedir         := true.B
      mretTarget        := csr.io.mret.pc
    }

    val csrIllegal = doCsr && csr.io.csr.illegal
    val aluLike    = go && !isLoad && !isStore && !u.isComplex && !u.serialize
    exWen(p)  := (aluLike || (doCsr && !csrIllegal)) && u.hasRd
    exData(p) := Mux(doCsr, csr.io.csr.rdata, alus(p).io.out.rdVal)

    // ==== int WB ====
    wbV(p)      := (aluLike || doCsr || doMret || serNop) && !killed(u.robTag)
    wbU(p)      := u
    wbWen(p)    := exWen(p)
    wbData(p)   := exData(p)
    wbExc(p)    := csrIllegal || (aluLike && u.fault)
    wbCause(p)  := Mux(csrIllegal, Trap.Illegal.U(5.W), Mux(u.fault, u.cause, 0.U))
    wbMisp(p)   := aluLike && alus(p).io.out.mispredict
    wbTarget(p) := alus(p).io.out.target

    prf.io.write(p).en   := wbV(p) && wbWen(p)
    prf.io.write(p).addr := wbU(p).prd
    prf.io.write(p).data := wbData(p)

    rob.io.complete(p).valid          := wbV(p)
    rob.io.complete(p).bits.robTag    := wbU(p).robTag
    rob.io.complete(p).bits.exception := wbExc(p)
    rob.io.complete(p).bits.cause     := wbCause(p)

    // ==== Record for replay: same cycle for every class, so groups stay in issue order ====
    recV(p) := exV(p) && !exOk(p) && !killed(u.robTag)
    recU(p) := u
    replayQ.io.push(p).valid := recV(p) && !killed(recU(p).robTag)
    replayQ.io.push(p).bits  := recU(p)

    mtLdV(p) := go && isLoad && !killed(u.robTag)
    mtLdU(p) := u
  }
  replayQ.io.flush.valid := flushValid
  replayQ.io.flush.bits  := flushTag

  // ---- Mispredict: the oldest one in WB, acted on in the next cycle ----
  val misp    = VecInit((0 until 2).map(p => wbV(p) && wbMisp(p)))
  val misp0   = misp(0) && (!misp(1) || AgeTag.isOlder(wbU(0).robTag, wbU(1).robTag, c.robTagBits))
  val mispU   = Mux(misp0, wbU(0), wbU(1))
  exMispValid  := misp.asUInt.orR && !killed(mispU.robTag)
  exMispTag    := mispU.robTag
  exMispTarget := Mux(misp0, wbTarget(0), wbTarget(1))
  exMispGh     := mispU.ghSnap
  exMispRas    := mispU.rasSnap

  // ==== Memory pipe: MT (LSQ read / store apply), MA, WB ====
  val maV = RegNext(ldResp.valid && !killed(ldResp.bits.robTag), false.B)
  val maR = RegNext(ldResp.bits)
  val mwV = RegNext(maV && !killed(maR.robTag), false.B)
  val mwR = RegNext(maR)
  prf.io.write(2).en                := mwV && mwR.hasRd
  prf.io.write(2).addr              := mwR.prd
  prf.io.write(2).data              := mwR.data
  rob.io.complete(2).valid          := mwV
  rob.io.complete(2).bits.robTag    := mwR.robTag
  rob.io.complete(2).bits.exception := false.B
  rob.io.complete(2).bits.cause     := 0.U

  for (p <- 0 until 2) {
    val st   = lsq.io.storeDone(p) // already gated by this cycle's flush
    val maSV = RegNext(st.valid, false.B)
    val maST = RegNext(st.bits)
    val wbSV = RegNext(maSV && !killed(maST), false.B)
    val wbST = RegNext(maST)
    rob.io.complete(5 + p).valid          := wbSV
    rob.io.complete(5 + p).bits.robTag    := wbST
    rob.io.complete(5 + p).bits.exception := false.B
    rob.io.complete(5 + p).bits.cause     := 0.U
  }

  // A load in MT without data this cycle missed. It stays in the LQ and completes on its own; its
  // dependents in the replay queue wait for it there (as RSD does for a running divide).
  val pendingLd = RegInit(0.U(c.physRegs.W))
  def prdBit(en: Bool, prd: UInt): UInt = Mux(en, UIntToOH(prd, c.physRegs), 0.U(c.physRegs.W))
  val pendClr = (prf.io.allocClear.map(a => prdBit(a.valid, a.bits)) :+
    prdBit(ldResp.valid && ldResp.bits.hasRd, ldResp.bits.prd)).reduce(_ | _)
  val pendSet = (0 until 2).map { p =>
    val hit = ldResp.valid && ldResp.bits.robTag === mtLdU(p).robTag
    prdBit(mtLdV(p) && mtLdU(p).hasRd && !hit && !killed(mtLdU(p).robTag), mtLdU(p).prd)
  }.reduce(_ | _)
  pendingLd              := (pendingLd & ~pendClr) | pendSet
  replayQ.io.pendingMask := pendingLd

  val replayCount = RegInit(0.U(32.W))
  replayCount            := replayCount + PopCount(replayQ.io.push.map(_.valid))
  io.replayCountLoadMiss := replayCount

  // ==== Complex pipe: mul EX1..EX3 then WB; the divider writes back when done (D-019) ====
  val pipeFlush = Wire(Valid(UInt(c.robTagBits.W)))
  pipeFlush.valid := flushValid
  pipeFlush.bits  := flushTag

  val cx = exU(0)
  mul.io.in.valid                   := exV(0) && exOk(0) && cx.isComplex && !cx.isDivOp
  mul.io.in.bits.robTag             := cx.robTag
  mul.io.in.bits.prd                := cx.prd
  mul.io.in.bits.hasRd              := cx.hasRd
  mul.io.in.bits.op                 := cx.inst(13, 12)
  mul.io.in.bits.a                  := exA(0)
  mul.io.in.bits.b                  := exB(0)
  mul.io.flushTag                   := pipeFlush
  prf.io.write(3).en                := mul.io.out.valid && mul.io.out.bits.hasRd
  prf.io.write(3).addr              := mul.io.out.bits.prd
  prf.io.write(3).data              := mul.io.out.bits.data
  rob.io.complete(3).valid          := mul.io.out.valid
  rob.io.complete(3).bits.robTag    := mul.io.out.bits.robTag
  rob.io.complete(3).bits.exception := false.B
  rob.io.complete(3).bits.cause     := 0.U

  // At most one divide exists between select and the divider (RSD reserves the divider at select).
  iq.io.divReady := div.io.req.ready && !replayQ.io.hasDiv && !anyOf { p =>
    (isV(p) && isU(p).isDivOp) || (rrV(p) && rrU(p).isDivOp) ||
    (exV(p) && exU(p).isDivOp) || (recV(p) && recU(p).isDivOp)
  }
  div.io.req.valid                  := exV(0) && exOk(0) && cx.isDivOp
  div.io.req.bits.robTag            := cx.robTag
  div.io.req.bits.prd               := cx.prd
  div.io.req.bits.hasRd             := cx.hasRd
  div.io.req.bits.op                := cx.inst(13, 12)
  div.io.req.bits.a                 := exA(0)
  div.io.req.bits.b                 := exB(0)
  div.io.flushTag                   := pipeFlush
  assert(!(div.io.req.valid && !div.io.req.ready), "a divide reached EX while the divider was busy")
  prf.io.write(4).en                := div.io.resp.valid && div.io.resp.bits.hasRd
  prf.io.write(4).addr              := div.io.resp.bits.prd
  prf.io.write(4).data              := div.io.resp.bits.data
  rob.io.complete(4).valid          := div.io.resp.valid
  rob.io.complete(4).bits.robTag    := div.io.resp.bits.robTag
  rob.io.complete(4).bits.exception := false.B
  rob.io.complete(4).bits.cause     := 0.U

  // ==== RR: read the PRF, or take a result that is still in the pipe ====
  // Sources as RSD `BypassController` (D-020): int EX, int WB, mem MA, mem WB; none from complex.
  // (valid, prd, data). Only real data is offered, so a miss falls through to the PRF `valid` bit.
  val bypass: Seq[(Bool, UInt, UInt)] =
    (0 until 2).map(p => (exWen(p), exU(p).prd, exData(p))) ++
      (0 until 2).map(p => (wbV(p) && wbWen(p), wbU(p).prd, wbData(p))) ++
      Seq((maV && maR.hasRd, maR.prd, maR.data), (mwV && mwR.hasRd, mwR.prd, mwR.data))
  def operand(port: PrfReadPort, prs: UInt): (UInt, Bool) = {
    port.addr := prs
    val hit = VecInit(bypass.map { case (v, prd, _) => v && prd === prs && prs =/= 0.U })
    (Mux(hit.asUInt.orR, Mux1H(hit, bypass.map(_._3)), port.data), port.valid || hit.asUInt.orR)
  }
  for (p <- 0 until 2) {
    val u        = rrU(p)
    val (a, aOk) = operand(prf.io.read(2 * p), u.prs1)
    val (b, bOk) = operand(prf.io.read(2 * p + 1), u.prs2)
    exV(p)  := rrV(p) && !killed(u.robTag)
    exU(p)  := u
    exA(p)  := a
    exB(p)  := b
    exOk(p) := (!u.hasRs1 || aOk) && (!u.hasRs2 || bOk)
  }

  io.flushHit := VecInit(
    Seq(
      anyOf(p => isV(p) && killed(isU(p).robTag)),
      anyOf(p => rrV(p) && killed(rrU(p).robTag)),
      anyOf(p => exV(p) && killed(exU(p).robTag)),
      anyOf(p => wbV(p) && killed(wbU(p).robTag)),
      anyOf(p => mtLdV(p) && killed(mtLdU(p).robTag)),
      maV && killed(maR.robTag),
      mwV && killed(mwR.robTag),
      anyOf(p => recV(p) && killed(recU(p).robTag))
    )
  ).asUInt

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
