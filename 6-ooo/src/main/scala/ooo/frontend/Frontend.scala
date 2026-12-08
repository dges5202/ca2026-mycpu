// SPDX-License-Identifier: MIT
package ooo.frontend

import chisel3._
import chisel3.util._
import ooo.common.{LineMemPort, MicroOp, Redirect}
import ooo.config.CoreConfig
import ooo.rename.RenameStage

/** M2: line fetch → width decode → rename, with fetch-time BTB+gshare. */
class Frontend(implicit c: CoreConfig) extends Module {
  val io = IO(new Bundle {
    val imem     = new LineMemPort(c.icacheLineBytes)
    val active   = Input(Bool())
    val redirect = Input(new Redirect)
    val stall    = Input(Bool())
    val out      = Output(Vec(c.renameWidth, new MicroOp))
    val bpUpdValid   = Input(Bool())
    val bpUpdPc      = Input(UInt(32.W))
    val bpUpdTarget  = Input(UInt(32.W))
    val bpUpdTaken   = Input(Bool())
    val bpUpdIsCond  = Input(Bool())
    val bpUpdPhtIdx  = Input(UInt(c.phtIdxBits.W))
    val bpUpdPhtPrev = Input(UInt(2.W))
    val ghRestore = Input(Valid(UInt(c.historyBits.W)))
    val rasRestore = Input(Valid(new Bundle {
      val stack = Vec(c.rasEntries, UInt(32.W))
      val sp    = UInt(log2Ceil(c.rasEntries).W)
    }))
  })

  val fetch    = Module(new Fetch)
  val bp       = Module(new BranchPredictor)
  val rename   = Module(new RenameStage)
  val decoders = Seq.fill(c.renameWidth)(Module(new Decode))

  fetch.io.imem     <> io.imem
  fetch.io.active   := io.active
  fetch.io.redirect := io.redirect

  bp.io.lookupPc := Mux(fetch.io.deq.valid, fetch.io.deq.bits(0).bits.pc, 0.U)

  val predTaken  = Wire(Vec(c.fetchWidth, Bool()))
  val predTarget = Wire(Vec(c.fetchWidth, UInt(32.W)))
  for (i <- 0 until c.fetchWidth) {
    if (i == 0) {
      predTaken(i)  := bp.io.predTaken
      predTarget(i) := bp.io.predTarget
    } else {
      predTaken(i)  := false.B
      predTarget(i) := 0.U
    }
  }
  fetch.io.predTaken  := predTaken
  fetch.io.predTarget := predTarget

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

  val decoded = Wire(Vec(c.renameWidth, new MicroOp))
  for (i <- 0 until c.renameWidth) {
    decoders(i).io.in.valid := fetch.io.deq.valid && fetch.io.deq.bits(i).valid
    decoders(i).io.in.bits  := fetch.io.deq.bits(i).bits
    decoded(i) := decoders(i).io.out
  }

  val head = decoded(0)
  when(fetch.io.deq.fire && head.valid && head.isCall) {
    rasPush.valid := true.B
    rasPush.bits  := head.pc + 4.U
  }
  when(fetch.io.deq.fire && head.valid && head.isReturn) {
    rasPop := true.B
  }
  bp.io.rasPush := rasPush
  bp.io.rasPop  := rasPop

  rename.io.in         := decoded
  rename.io.stall      := io.stall
  fetch.io.deq.ready   := rename.io.ready && !io.stall
  io.out               := rename.io.out
}
