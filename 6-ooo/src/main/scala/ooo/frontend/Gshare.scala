// SPDX-License-Identifier: MIT
package ooo.frontend

import chisel3._
import chisel3.util._
import ooo.config.CoreConfig

/** RSD-matched gshare PHT (docs/08 §2.1).
  *
  * Index: 11-bit PC[12:2]; GH XOR into the **high** 10 bits; LSB of PC index kept.
  * Counters: 2-bit saturating, reset to weak taken (2). Taken = MSB.
  */
class Gshare(implicit c: CoreConfig) extends Module {
  require(isPow2(c.phtEntries) && c.historyBits == c.phtIdxBits - 1)

  val io = IO(new Bundle {
    val lookupPc    = Input(UInt(32.W))
    val predTaken   = Output(Bool())
    val phtPrev     = Output(UInt(2.W))
    val phtIdx      = Output(UInt(c.phtIdxBits.W))
    val updateValid = Input(Bool())
    val updateIdx   = Input(UInt(c.phtIdxBits.W))
    val updatePrev  = Input(UInt(2.W))
    val updateTaken = Input(Bool())
    val ghSpecValid = Input(Bool())
    val ghSpecTaken = Input(Bool())
    val ghOut       = Output(UInt(c.historyBits.W))
    val ghRestore   = Input(Valid(UInt(c.historyBits.W)))
  })

  val pht = RegInit(VecInit(Seq.fill(c.phtEntries)(2.U(2.W))))
  val gh  = RegInit(0.U(c.historyBits.W))

  val idx = Gshare.index(io.lookupPc, gh, c.historyBits)
  val ctr = pht(idx)
  io.predTaken := ctr(1)
  io.phtPrev   := ctr
  io.phtIdx    := idx
  io.ghOut     := gh

  when(io.ghRestore.valid) {
    gh := io.ghRestore.bits
  }.elsewhen(io.ghSpecValid) {
    gh := Cat(gh(c.historyBits - 2, 0), io.ghSpecTaken.asUInt)
  }

  when(io.updateValid) {
    val next = Mux(
      io.updateTaken,
      Mux(io.updatePrev === 3.U, 3.U, io.updatePrev + 1.U),
      Mux(io.updatePrev === 0.U, 0.U, io.updatePrev - 1.U)
    )
    pht(io.updateIdx) := next
  }
}

object Gshare {
  /** PC[12:2] with GH XOR'd into the high historyBits of that 11-bit index. */
  def index(pc: UInt, gh: UInt, historyBits: Int): UInt = {
    val pcIdx = pc(12, 2)
    Cat(pcIdx(historyBits, 1) ^ gh(historyBits - 1, 0), pcIdx(0))
  }
}
