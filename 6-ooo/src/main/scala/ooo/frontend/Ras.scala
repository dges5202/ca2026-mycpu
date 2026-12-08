// SPDX-License-Identifier: MIT
package ooo.frontend

import chisel3._
import chisel3.util._
import ooo.config.CoreConfig

/** Return address stack. Full snapshot restore when config.rasRestore (D-012 / D-027). */
class Ras(implicit c: CoreConfig) extends Module {
  private val spBits = log2Ceil(c.rasEntries)

  val io = IO(new Bundle {
    val push     = Input(Valid(UInt(32.W)))
    val pop      = Input(Bool())
    val peek     = Output(UInt(32.W))
    val snapshot = Output(Vec(c.rasEntries, UInt(32.W)))
    val sp       = Output(UInt(spBits.W))
    val restore  = Input(Valid(new Bundle {
      val stack = Vec(c.rasEntries, UInt(32.W))
      val sp    = UInt(spBits.W)
    }))
  })

  val stack = RegInit(VecInit(Seq.fill(c.rasEntries)(0.U(32.W))))
  val sp    = RegInit(0.U(spBits.W))

  io.snapshot := stack
  io.sp       := sp
  io.peek     := stack((sp - 1.U)(spBits - 1, 0))

  if (c.rasRestore) {
    when(io.restore.valid) {
      stack := io.restore.bits.stack
      sp    := io.restore.bits.sp
    }.elsewhen(io.push.valid) {
      stack(sp) := io.push.bits
      sp        := sp + 1.U
    }.elsewhen(io.pop) {
      sp := sp - 1.U
    }
  } else {
    when(io.push.valid) {
      stack(sp) := io.push.bits
      sp        := sp + 1.U
    }.elsewhen(io.pop) {
      sp := sp - 1.U
    }
  }
}
