// SPDX-License-Identifier: MIT
package ooo.frontend

import chisel3._
import chisel3.util._
import ooo.common.{MemPort, MicroOp, Redirect}
import ooo.config.CoreConfig
import ooo.rename.RenameStage

/** M2 first half: sequential fetch → decode → rename (no BP / no dispatch yet). */
class Frontend(implicit c: CoreConfig) extends Module {
  val io = IO(new Bundle {
    val imem     = new MemPort
    val active   = Input(Bool())
    val redirect = Input(new Redirect)
    val stall    = Input(Bool())
    val out      = Output(Vec(c.renameWidth, new MicroOp))
  })

  val fetch  = Module(new Fetch)
  val decode = Module(new Decode)
  val rename = Module(new RenameStage)

  fetch.io.imem     <> io.imem
  fetch.io.active   := io.active
  fetch.io.redirect := io.redirect

  // Present decode of the head word; take it only when rename is ready.
  decode.io.in.valid := fetch.io.deq.valid
  decode.io.in.bits  := fetch.io.deq.bits

  val decoded = Wire(Vec(c.renameWidth, new MicroOp))
  for (i <- 0 until c.renameWidth) {
    decoded(i) := 0.U.asTypeOf(new MicroOp)
  }
  decoded(0) := decode.io.out

  rename.io.in    := decoded
  rename.io.stall := io.stall
  fetch.io.deq.ready := rename.io.ready && !io.stall
  io.out := rename.io.out
}
