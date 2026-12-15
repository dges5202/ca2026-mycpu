// SPDX-License-Identifier: MIT
package ooo.frontend

import chisel3._
import chisel3.util._
import ooo.config.CoreConfig

class BtbEntry(implicit c: CoreConfig) extends Bundle {
  val valid  = Bool()
  val tag    = UInt(c.btbTagBits.W)
  val target = UInt(c.btbTargetBits.W) // bits [14:2] (RSD); higher bits from lookup PC
  val isCond = Bool()                  // conditional branch (vs jal/jalr)
}

/** RSD-matched BTB: index PC[11:2], 4-bit partial tag, 13-bit target (docs/08 §2.1). */
class Btb(implicit c: CoreConfig) extends Module {
  require(isPow2(c.btbEntries))

  val io = IO(new Bundle {
    val lookupPc = Input(UInt(32.W))
    val hit      = Output(Bool())
    val target   = Output(UInt(32.W))
    val isCond   = Output(Bool())
    val updateValid = Input(Bool())
    val updatePc    = Input(UInt(32.W))
    val updateTarget = Input(UInt(32.W))
    val updateIsCond = Input(Bool())
  })

  val table = RegInit(VecInit(Seq.fill(c.btbEntries)(0.U.asTypeOf(new BtbEntry))))

  def index(pc: UInt): UInt = pc(11, 2)
  // Tag sits just above the index bits: PC[15:12] for 4-bit tag
  def tag(pc: UInt): UInt = pc(11 + c.btbTagBits, 12)

  val idx = index(io.lookupPc)
  val e   = table(idx)
  val hit = e.valid && e.tag === tag(io.lookupPc)
  io.hit    := hit
  io.isCond := e.isCond
  // Reconstruct: high bits from lookup PC, low from entry
  io.target := Cat(io.lookupPc(31, c.btbTargetBits + 2), e.target, 0.U(2.W))

  when(io.updateValid) {
    val uidx = index(io.updatePc)
    val ne   = Wire(new BtbEntry)
    ne.valid  := true.B
    ne.tag    := tag(io.updatePc)
    ne.target := io.updateTarget(c.btbTargetBits + 1, 2)
    ne.isCond := io.updateIsCond
    table(uidx) := ne
  }
}
