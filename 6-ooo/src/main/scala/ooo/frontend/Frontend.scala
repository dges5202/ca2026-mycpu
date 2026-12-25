// SPDX-License-Identifier: MIT
package ooo.frontend

import chisel3._
import chisel3.util._
import ooo.common.{CommitRecord, FetchedInst, LineMemPort, MicroOp, RasSnapshot, Redirect, UndoRecord}
import ooo.config.CoreConfig
import ooo.rename.RenameStage

/** One fetched slot with its prediction (RSD `PreDecodeStageRegPath`). */
class PredictedInst(implicit c: CoreConfig) extends Bundle {
  val inst       = new FetchedInst
  val predTaken  = Bool()
  val predTarget = UInt(32.W)
  val predValid  = Bool()
  val ghSnap     = UInt(c.historyBits.W)
  val phtPrev    = UInt(2.W)
}

/** Front-end stages as RSD (D-016, ADR-0008): NextPC | Fetch | PreDecode | Decode | Rename.
  *
  *  - NP: next-PC selection and I$ request (in `Fetch`).
  *  - IF: line buffer, branch prediction, history shift.
  *  - PD: instruction decode.
  *  - ID: jal / return / false-hit check and RAS. A correction is registered and acts in RN.
  *  - RN: rename; `out` allocates the ROB and LSQ entries in `Core`, which holds the dispatch stage.
  *
  * Central control (D-024): when RN cannot allocate, every stage holds. `redirect` empties all stages.
  */
class Frontend(implicit c: CoreConfig) extends Module {
  val io = IO(new Bundle {
    val imem     = new LineMemPort(c.icacheLineBytes, c.fetchMaxLines)
    val active   = Input(Bool())
    val redirect = Input(new Redirect) // external (EX mispredict / recovery)
    /** With `redirect`: rename the instruction at the target as a serialized op (device-load refetch, D-092). */
    val serialNext = Input(Bool())
    val stall    = Input(Bool()) // the back end cannot take the group in RN
    val out      = Output(Vec(c.renameWidth, new MicroOp))
    /** With `out`: the RAS after the instruction, to restore after a recovery at it (D-012, D-073). */
    val outRas   = Output(Vec(c.renameWidth, new RasSnapshot))
    val undo     = Input(Vec(c.renameWidth, new UndoRecord))
    val commit   = Input(Vec(c.commitWidth, Valid(new CommitRecord)))
    val decodeRedirect = Output(new Redirect)
    val decodeInfoPc   = Output(UInt(32.W))
    val decodeInfoKind = Output(UInt(2.W))
    /** Branch results from the int lanes' WB, to train the BTB and PHT (RSD `brResult`). */
    val bpUpd        = Input(Vec(c.intIssueWidth, Valid(new BrResult)))
    val ghRestore  = Input(Valid(UInt(c.historyBits.W)))
    val ghRestoreShift = Input(Bool()) // `ghRestore` is an EX mispredict (RSD `Gshare` timing, D-098)
    val rasRestore = Input(Valid(new RasSnapshot))
    /** IF, PD (with the extra stages before it), ID, RN hold an instruction (bit 0 = IF). */
    val occupied   = Output(UInt(4.W))
    /** `occupied`, with bit 0 from a register: a line that missed in the I$ counts until it is found to have missed. */
    val occupiedR  = Output(UInt(4.W))
    /** A line is taken from the I$ in this cycle: bit 0 of `occupiedR` is set in the next. */
    val lineKeep   = Output(Bool())
    /** With no instruction in IF to RN and none in the ROB: the pc of the next instruction to execute. */
    val nextPc     = Output(UInt(32.W))
    /** Instructions that leave IF in this cycle (0: no group leaves). */
    val fetched    = Output(UInt(log2Ceil(c.fetchWidth + 1).W))
    /** RN holds a serialized op (alone, in slot 0), and whether it is a fence (D-090). */
    val rnSerial   = Output(Bool())
    val rnFence    = Output(Bool())
    /** The group in RN needs more physical registers than are free. */
    val rnNoReg    = Output(Bool())
    /** Slots in RN, whether or not they leave it in this cycle, and whether rename has the registers for them. */
    val rnValid    = Output(Vec(c.renameWidth, Bool()))
    val rnReady    = Output(Bool())
    /** The predictor's tables are set after reset. */
    val bpReady    = Output(Bool())
  })

  val fetch    = Module(new Fetch)
  val bp       = Module(new BranchPredictor)
  val rename   = Module(new RenameStage)
  val decoders = Seq.fill(c.renameWidth)(Module(new Decode))
  val decRedir = Module(new DecodeRedirect)

  // Stage registers. The valid bit of ID and RN slots is `MicroOp.valid`.
  val pdV     = RegInit(VecInit(Seq.fill(c.fetchWidth)(false.B)))
  val pdI     = Reg(Vec(c.fetchWidth, new PredictedInst))
  // the empty stages of `frontEndStages`, between IF and PD
  val extraV  = Seq.fill(c.frontEndStages - 5)(RegInit(VecInit(Seq.fill(c.fetchWidth)(false.B))))
  val extraI  = Seq.fill(c.frontEndStages - 5)(Reg(Vec(c.fetchWidth, new PredictedInst)))
  val idU     = RegInit(VecInit(Seq.fill(c.renameWidth)(0.U.asTypeOf(new MicroOp))))
  val rnU     = RegInit(VecInit(Seq.fill(c.renameWidth)(0.U.asTypeOf(new MicroOp))))
  val rnRas   = Reg(Vec(c.renameWidth, new RasSnapshot))
  io.outRas  := rnRas
  val rnRedir = RegInit(0.U.asTypeOf(new Redirect)) // correction found in ID by the group now in RN
  val rnInfoPc   = RegInit(0.U(32.W))
  val rnInfoKind = RegInit(0.U(2.W))

  // ==== Stall and clear ====
  val clear    = io.redirect.valid
  val rnAny    = rnU.map(_.valid).reduce(_ || _)
  io.rnNoReg  := rnAny && !rename.io.ready
  io.rnValid  := VecInit(rnU.map(_.valid))
  io.rnReady  := rename.io.ready
  val stall    = rnAny && (!rename.io.ready || io.stall)
  val decFire  = rnRedir.valid && !stall // waits with its group, as RSD: an RN stall wins over the flush
  val clearUp  = clear || decFire        // empties IF, PD and ID
  io.occupied := Cat(rnAny, idU.map(_.valid).reduce(_ || _), (pdV +: extraV).map(_.asUInt.orR).reduce(_ || _), fetch.io.deq.valid)
  io.occupiedR := Cat(io.occupied(3, 1), fetch.io.held)
  io.lineKeep  := fetch.io.keep

  val fetchRedir = Wire(new Redirect)
  fetchRedir.valid  := clearUp
  fetchRedir.target := Mux(clear, io.redirect.target, rnRedir.target)
  io.decodeRedirect.valid  := decFire && !clear
  io.decodeRedirect.target := rnRedir.target
  io.decodeInfoPc   := rnInfoPc
  io.decodeInfoKind := rnInfoKind

  fetch.io.imem      <> io.imem
  io.bpReady         := bp.io.ready
  fetch.io.active    := io.active && bp.io.ready // fetch waits until the predictor's tables are set after reset
  fetch.io.redirect  := fetchRedir
  fetch.io.serialNext := clear && io.serialNext
  fetch.io.deq.ready := !stall
  io.nextPc          := fetch.io.nextPc
  io.fetched := Mux(fetch.io.deq.fire && !clearUp, PopCount(fetch.io.deq.bits.map(_.valid)), 0.U)

  // ==== IF: prediction ====
  for (i <- 0 until c.fetchWidth) {
    bp.io.lookupEn(i) := fetch.io.deq.valid && fetch.io.deq.bits(i).valid
    bp.io.lookupPc(i) := fetch.io.deq.bits(i).bits.pc
    bp.io.nextPcFire(i) := fetch.io.nextSlotPcFire(i)
    bp.io.nextPcHold(i) := fetch.io.nextSlotPcHold(i)
    bp.io.slotPc(i)     := fetch.io.slotPc(i)
  }
  bp.io.lookupFire    := fetch.io.deq.fire
  bp.io.lineKeep      := fetch.io.keep
  for (i <- 0 until c.fetchWidth) {
    bp.io.lineValid(i) := fetch.io.deq.valid && fetch.io.lineValid(i)
  }
  bp.io.ifStallPrev    := RegNext(fetch.io.deq.valid && !fetch.io.deq.ready, false.B)
  bp.io.ghRestoreShift := io.ghRestoreShift
  fetch.io.predTaken  := bp.io.predTaken
  fetch.io.predTakenRaw := bp.io.predTakenRaw
  fetch.io.predTarget := bp.io.predTarget

  bp.io.ghRestore  := io.ghRestore
  bp.io.rasRestore := io.rasRestore
  // branch results train the predictor a cycle after WB (D-120: the kill check from the ROB's flush and the update queues
  // were one of the slowest paths)
  bp.io.upd        := RegNext(VecInit(io.bpUpd.map { u => val r = WireInit(u); r }), 0.U.asTypeOf(io.bpUpd))

  val ifV = Wire(Vec(c.fetchWidth, Bool()))
  val ifI = Wire(Vec(c.fetchWidth, new PredictedInst))
  for (i <- 0 until c.fetchWidth) {
    ifV(i)            := fetch.io.deq.valid && fetch.io.deq.bits(i).valid
    ifI(i).inst       := fetch.io.deq.bits(i).bits
    ifI(i).predTaken  := bp.io.predTaken(i)
    ifI(i).predTarget := bp.io.predTarget(i)
    ifI(i).predValid  := bp.io.predValid(i)
    ifI(i).ghSnap     := bp.io.ghSnap(i)
    ifI(i).phtPrev    := bp.io.phtPrev(i)
  }
  when(!stall) {
    for (((v, u), (prevV, prevI)) <- (extraV :+ pdV).zip(extraI :+ pdI).zip((ifV +: extraV).zip(ifI +: extraI))) {
      v := prevV
      u := prevI
    }
  }

  // ==== PD: decode ====
  for (i <- 0 until c.renameWidth) {
    decoders(i).io.in.valid := pdV(i)
    decoders(i).io.in.bits  := pdI(i).inst
    when(!stall) {
      idU(i)            := decoders(i).io.out
      idU(i).predTaken  := pdI(i).predTaken
      idU(i).predTarget := pdI(i).predTarget
      idU(i).predValid  := pdI(i).predValid
      idU(i).ghSnap     := pdI(i).ghSnap
      idU(i).phtPrev    := pdI(i).phtPrev
    }
  }

  // ==== ID: correct the prediction, update the RAS ====
  val idFire = !stall && !clearUp
  decRedir.io.in      := idU
  decRedir.io.fire    := idFire
  decRedir.io.rasPeek := bp.io.rasPeek
  val afterKill = Wire(Vec(c.renameWidth, new MicroOp))
  for (i <- 0 until c.renameWidth) {
    afterKill(i)         := decRedir.io.out(i)
    afterKill(i).valid   := idU(i).valid && !decRedir.io.kill(i)
  }

  // Speculative RAS: oldest surviving call/return in the group (incl. slot 1, D-073). A group that a
  // correction clears does not touch the RAS (RSD updates it there; RAS recovery is our difference, D-012).
  val callOh = VecInit(afterKill.map(u => u.valid && u.isCall)).asUInt
  val retOh  = VecInit(afterKill.map(u => u.valid && u.isReturn)).asUInt
  bp.io.rasPush.valid := idFire && callOh.orR
  bp.io.rasPush.bits  := Mux1H(PriorityEncoderOH(callOh), afterKill.map(_.pc)) + 4.U
  bp.io.rasPop        := idFire && retOh.orR && !callOh.orR

  // RAS snapshot for recovery (D-012): from the group's call or return on, it includes that push or pop, so a
  // mispredicted call keeps its own return address (item 0c).
  val rasOpOh  = PriorityEncoderOH(Mux(callOh.orR, callOh, retOh))
  val rasAfter = Wire(new RasSnapshot)
  rasAfter := bp.io.rasSnap
  when(callOh.orR) {
    rasAfter.stack(bp.io.rasSnap.sp) := bp.io.rasPush.bits
    rasAfter.sp                      := bp.io.rasSnap.sp + 1.U
  }.elsewhen(retOh.orR) {
    rasAfter.sp := bp.io.rasSnap.sp - 1.U
  }
  for (i <- 0 until c.renameWidth) {
    val fromOp = (0 to i).map(j => rasOpOh(j)).reduce(_ || _)
    when(!stall)(rnRas(i) := Mux(fromOp, rasAfter, bp.io.rasSnap))
  }

  when(!stall) {
    rnU     := afterKill
    rnRedir := decRedir.io.redirect
    rnInfoPc := decRedir.io.infoPc
    rnInfoKind := decRedir.io.infoKind
  }

  // ==== RN ====
  io.rnSerial := rnU(0).valid && (Fetch.serialized(rnU(0).inst) || rnU(0).devSerial)
  io.rnFence  := rnU(0).inst(6, 0) === "b0001111".U
  assert(
    !(1 until c.renameWidth).map(i => rnU(i).valid && (Fetch.serialized(rnU(i).inst) || rnU(i).devSerial)).reduce(_ || _),
    "a serialized op reached rename outside slot 0"
  )
  rename.io.in     := rnU
  rename.io.stall  := io.stall || clear
  rename.io.undo   := io.undo
  rename.io.commit := io.commit
  io.out           := rename.io.out

  if (c.pipeLog) {
    val cycle = RegInit(0.U(32.W))
    cycle := cycle + 1.U
    for (i <- 0 until c.fetchWidth) {
      when(ifV(i)) { printf(cf"PL $cycle%d IF $i%d ${ifI(i).inst.pc}%x ${ifI(i).inst.inst}%x\n") }
    }
    printf(cf"PL $cycle%d FE $stall%d $clearUp%d ${VecInit(rnU.map(_.valid)).asUInt}%d ${c.frontEndStages}%d\n")
  }

  when(clearUp) {
    (pdV +: extraV).foreach(_.foreach(_ := false.B))
    idU.foreach(_.valid := false.B)
    rnU.foreach(_.valid := false.B)
    rnRedir.valid := false.B
  }
}
