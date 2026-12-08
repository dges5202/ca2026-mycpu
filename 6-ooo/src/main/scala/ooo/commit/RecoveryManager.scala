// SPDX-License-Identifier: MIT
package ooo.commit

import chisel3._
import chisel3.util._
import ooo.common.{RasSnapshot, Redirect, UndoRecord}
import ooo.config.CoreConfig

/** ROB-walk recovery coordinator (ADR-0002 / D-008).
  *
  * On `start`, redirects the frontend and restores GH/RAS. While `busy`, consumes up to
  * `renameWidth` undo records per cycle (newest first) until `youngerCount` is drained.
  * `lastPenalty` / `penaltyValid` report walk latency for the mispredict penalty hook.
  */
class RecoveryManager(implicit c: CoreConfig) extends Module {
  val io = IO(new Bundle {
    val start = Input(Valid(new Bundle {
      val target       = UInt(32.W)
      val gh           = UInt(c.historyBits.W)
      val ras          = new RasSnapshot
      val youngerCount = UInt(c.robTagBits.W)
    }))
    val undoIn       = Input(Vec(c.renameWidth, new UndoRecord))
    val undoOut      = Output(Vec(c.renameWidth, new UndoRecord))
    val busy         = Output(Bool())
    val redirect     = Output(new Redirect)
    val ghRestore    = Output(Valid(UInt(c.historyBits.W)))
    val rasRestore   = Output(Valid(new RasSnapshot))
    val lastPenalty  = Output(UInt(16.W))
    val penaltyValid = Output(Bool())
  })

  val busy    = RegInit(false.B)
  val remain  = RegInit(0.U(c.robTagBits.W))
  val target  = RegInit(0.U(32.W))
  val cycles  = RegInit(0.U(16.W))
  val lastPen = RegInit(0.U(16.W))

  val penValid = WireDefault(false.B)
  io.busy         := busy
  io.lastPenalty  := lastPen
  io.penaltyValid := penValid

  io.redirect.valid   := false.B
  io.redirect.target  := target
  io.ghRestore.valid  := false.B
  io.ghRestore.bits   := 0.U
  io.rasRestore.valid := false.B
  io.rasRestore.bits  := 0.U.asTypeOf(new RasSnapshot)
  io.undoOut.foreach(_ := 0.U.asTypeOf(new UndoRecord))

  when(io.start.valid && !busy) {
    val n0 = io.start.bits.youngerCount
    busy   := n0 =/= 0.U
    remain := n0
    target := io.start.bits.target
    cycles := 1.U // start cycle counts
    io.redirect.valid   := true.B
    io.redirect.target  := io.start.bits.target
    io.ghRestore.valid  := true.B
    io.ghRestore.bits   := io.start.bits.gh
    io.rasRestore.valid := true.B
    io.rasRestore.bits  := io.start.bits.ras
    when(n0 === 0.U) {
      lastPen  := 1.U
      penValid := true.B
    }
  }.elsewhen(busy) {
    val n    = Mux(remain > c.renameWidth.U, c.renameWidth.U, remain)
    val next = remain - n
    for (i <- 0 until c.renameWidth) {
      val use = i.U < n
      io.undoOut(i).valid    := use && io.undoIn(i).valid
      io.undoOut(i).lrd      := io.undoIn(i).lrd
      io.undoOut(i).stalePrd := io.undoIn(i).stalePrd
      io.undoOut(i).prd      := io.undoIn(i).prd
    }
    remain := next
    cycles := cycles + 1.U
    when(next === 0.U) {
      busy     := false.B
      lastPen  := cycles + 1.U
      penValid := true.B
    }
  }
}
