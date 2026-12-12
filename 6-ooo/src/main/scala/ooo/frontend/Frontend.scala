// SPDX-License-Identifier: MIT
package ooo.frontend

import chisel3._
import chisel3.util._
import ooo.common.{CommitRecord, LineMemPort, MicroOp, RasSnapshot, Redirect, UndoRecord}
import ooo.config.CoreConfig
import ooo.rename.RenameStage

/** M2: line fetch → dual-slot BP → decode (+ RAS/jal redirect) → rename. */
class Frontend(implicit c: CoreConfig) extends Module {
  val io = IO(new Bundle {
    val imem     = new LineMemPort(c.icacheLineBytes)
    val active   = Input(Bool())
    val redirect = Input(new Redirect) // external (EX mispredict / recovery)
    val stall    = Input(Bool())
    val out      = Output(Vec(c.renameWidth, new MicroOp))
    val undo     = Input(Vec(c.renameWidth, new UndoRecord))
    val commit   = Input(Vec(c.commitWidth, Valid(new CommitRecord)))
    val decodeRedirect = Output(new Redirect)
    val bpUpdValid   = Input(Bool())
    val bpUpdPc      = Input(UInt(32.W))
    val bpUpdTarget  = Input(UInt(32.W))
    val bpUpdTaken   = Input(Bool())
    val bpUpdIsCond  = Input(Bool())
    val bpUpdPhtIdx  = Input(UInt(c.phtIdxBits.W))
    val bpUpdPhtPrev = Input(UInt(2.W))
    val ghRestore  = Input(Valid(UInt(c.historyBits.W)))
    val rasRestore = Input(Valid(new RasSnapshot))
  })

  val fetch    = Module(new Fetch)
  val bp       = Module(new BranchPredictor)
  val rename   = Module(new RenameStage)
  val decoders = Seq.fill(c.renameWidth)(Module(new Decode))
  val decRedir = Module(new DecodeRedirect)

  // Merge external redirect with decode redirect (external wins)
  val fetchRedir = Wire(new Redirect)
  fetchRedir.valid  := io.redirect.valid || decRedir.io.redirect.valid
  fetchRedir.target := Mux(io.redirect.valid, io.redirect.target, decRedir.io.redirect.target)
  io.decodeRedirect := decRedir.io.redirect

  fetch.io.imem     <> io.imem
  fetch.io.active   := io.active
  fetch.io.redirect := fetchRedir

  val lookupEn = Wire(Vec(c.fetchWidth, Bool()))
  val lookupPc = Wire(Vec(c.fetchWidth, UInt(32.W)))
  for (i <- 0 until c.fetchWidth) {
    lookupEn(i) := fetch.io.deq.valid && fetch.io.deq.bits(i).valid
    lookupPc(i) := fetch.io.deq.bits(i).bits.pc
  }
  bp.io.lookupPc := lookupPc
  bp.io.lookupEn := lookupEn
  fetch.io.predTaken  := bp.io.predTaken
  fetch.io.predTarget := bp.io.predTarget

  bp.io.ghRestore  := io.ghRestore
  bp.io.rasRestore := io.rasRestore
  bp.io.updValid   := io.bpUpdValid
  bp.io.updPc      := io.bpUpdPc
  bp.io.updTarget  := io.bpUpdTarget
  bp.io.updTaken   := io.bpUpdTaken
  bp.io.updIsCond  := io.bpUpdIsCond
  bp.io.updPhtIdx  := io.bpUpdPhtIdx
  bp.io.updPhtPrev := io.bpUpdPhtPrev

  val rasPush = Wire(Valid(UInt(32.W)))
  val rasPop  = Wire(Bool())
  rasPush.valid := false.B
  rasPush.bits  := 0.U
  rasPop        := false.B
  bp.io.rasPush := rasPush
  bp.io.rasPop  := rasPop

  val decoded = Wire(Vec(c.renameWidth, new MicroOp))
  for (i <- 0 until c.renameWidth) {
    decoders(i).io.in.valid := fetch.io.deq.valid && fetch.io.deq.bits(i).valid
    decoders(i).io.in.bits  := fetch.io.deq.bits(i).bits
    val d = Wire(new MicroOp)
    d := decoders(i).io.out
    d.predTaken  := bp.io.predTaken(i)
    d.predTarget := bp.io.predTarget(i)
    d.predValid  := bp.io.predValid(i)
    d.ghSnap     := bp.io.ghSnap
    d.rasSnap    := bp.io.rasSnap
    decoded(i) := d
  }

  decRedir.io.in      := decoded
  decRedir.io.fire    := fetch.io.deq.fire
  decRedir.io.rasPeek := bp.io.rasPeek

  val afterKill = Wire(Vec(c.renameWidth, new MicroOp))
  for (i <- 0 until c.renameWidth) {
    afterKill(i)       := decoded(i)
    afterKill(i).valid := decoded(i).valid && !decRedir.io.kill(i)
  }

  // Speculative RAS: oldest surviving call/return in the fetch group (incl. slot 1, D-073)
  val callOh = VecInit(afterKill.map(u => u.valid && u.isCall))
  val retOh  = VecInit(afterKill.map(u => u.valid && u.isReturn))
  val callSel = PriorityEncoderOH(callOh.asUInt)
  val retSel  = PriorityEncoderOH(retOh.asUInt)
  when(fetch.io.deq.fire && callOh.asUInt.orR) {
    rasPush.valid := true.B
    rasPush.bits  := Mux1H(callSel, afterKill.map(_.pc)) + 4.U
  }
  when(fetch.io.deq.fire && retOh.asUInt.orR && !callOh.asUInt.orR) {
    rasPop := true.B
  }

  rename.io.in       := afterKill
  rename.io.stall    := io.stall
  rename.io.undo     := io.undo
  rename.io.commit   := io.commit
  fetch.io.deq.ready := rename.io.ready && !io.stall
  io.out             := rename.io.out
}
