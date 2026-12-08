// SPDX-License-Identifier: MIT
package ooo.csr

import chisel3._
import chisel3.util._
import ooo.config.CoreConfig

/** T3-04-shaped `mcycle` / `minstret` until full [[CsrFile]] is adapted from Lab vendor.
  *
  * - `mcycle` increments every cycle unless inhibited.
  * - `minstret` increments by `retireCount` when not inhibited and no trap this cycle
  *   (trapping instruction does not retire).
  */
class RetireCounters(implicit c: CoreConfig) extends Module {
  val io = IO(new Bundle {
    val retireCount   = Input(UInt(log2Ceil(c.commitWidth + 1).W))
    val trapTaken     = Input(Bool())
    val inhibitCycle  = Input(Bool()) // mcountinhibit.CY
    val inhibitInstret = Input(Bool()) // mcountinhibit.IR
    val mcycle        = Output(UInt(64.W))
    val minstret      = Output(UInt(64.W))
  })

  val mcycle   = RegInit(0.U(64.W))
  val minstret = RegInit(0.U(64.W))
  io.mcycle   := mcycle
  io.minstret := minstret

  when(!io.inhibitCycle) {
    mcycle := mcycle + 1.U
  }
  val retired = Mux(io.trapTaken, 0.U, io.retireCount)
  when(!io.inhibitInstret && retired =/= 0.U) {
    minstret := minstret + retired
  }
}
