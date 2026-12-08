// SPDX-License-Identifier: MIT
package ooo.frontend

import chisel3._
import chisel3.util._
import ooo.config.CoreConfig

/** Fetch-time BTB + gshare. RAS peek for decode / future fetch-RAS (D-035). */
class BranchPredictor(implicit c: CoreConfig) extends Module {
  val io = IO(new Bundle {
    val lookupPc   = Input(UInt(32.W))
    val predValid  = Output(Bool())
    val predTaken  = Output(Bool())
    val predTarget = Output(UInt(32.W))
    val isCond     = Output(Bool())
    val ghSnap     = Output(UInt(c.historyBits.W))
    val phtPrev    = Output(UInt(2.W))
    val phtIdx     = Output(UInt(c.phtIdxBits.W))
    val rasPeek    = Output(UInt(32.W))
    val rasSnap    = Output(Vec(c.rasEntries, UInt(32.W)))
    val rasSp      = Output(UInt(log2Ceil(c.rasEntries).W))
    val ghRestore = Input(Valid(UInt(c.historyBits.W)))
    val rasRestore = Input(Valid(new Bundle {
      val stack = Vec(c.rasEntries, UInt(32.W))
      val sp    = UInt(log2Ceil(c.rasEntries).W)
    }))
    val rasPush = Input(Valid(UInt(32.W)))
    val rasPop  = Input(Bool())
    val updValid   = Input(Bool())
    val updPc      = Input(UInt(32.W))
    val updTarget  = Input(UInt(32.W))
    val updTaken   = Input(Bool())
    val updIsCond  = Input(Bool())
    val updPhtIdx  = Input(UInt(c.phtIdxBits.W))
    val updPhtPrev = Input(UInt(2.W))
  })

  val gshare = Module(new Gshare)
  val btb    = Module(new Btb)
  val ras    = Module(new Ras)

  btb.io.lookupPc    := io.lookupPc
  gshare.io.lookupPc := io.lookupPc

  val hit = btb.io.hit
  io.predValid  := hit
  io.isCond     := btb.io.isCond
  io.predTaken  := hit && Mux(btb.io.isCond, gshare.io.predTaken, true.B)
  io.predTarget := btb.io.target
  io.ghSnap     := gshare.io.ghOut
  io.phtPrev    := gshare.io.phtPrev
  io.phtIdx     := gshare.io.phtIdx
  io.rasPeek    := ras.io.peek
  io.rasSnap    := ras.io.snapshot
  io.rasSp      := ras.io.sp

  // RSD: speculative GH only when BTB hits a conditional branch
  gshare.io.ghSpecValid := hit && btb.io.isCond
  gshare.io.ghSpecTaken := gshare.io.predTaken
  gshare.io.ghRestore   := io.ghRestore
  gshare.io.updateValid := io.updValid && io.updIsCond
  gshare.io.updateIdx   := io.updPhtIdx
  gshare.io.updatePrev  := io.updPhtPrev
  gshare.io.updateTaken := io.updTaken

  btb.io.updateValid   := io.updValid && io.updTaken
  btb.io.updatePc      := io.updPc
  btb.io.updateTarget  := io.updTarget
  btb.io.updateIsCond  := io.updIsCond

  ras.io.push    := io.rasPush
  ras.io.pop     := io.rasPop
  ras.io.restore := io.rasRestore
}
