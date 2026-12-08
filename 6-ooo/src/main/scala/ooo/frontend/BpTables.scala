// SPDX-License-Identifier: MIT
package ooo.frontend

import chisel3._
import chisel3.util._
import ooo.config.CoreConfig

/** Shared BTB + gshare state with `fetchWidth` combinatorial read ports. */
class BpTables(implicit c: CoreConfig) extends Module {
  val n = c.fetchWidth
  require(isPow2(c.phtEntries) && c.historyBits == c.phtIdxBits - 1)
  require(isPow2(c.btbEntries))

  val io = IO(new Bundle {
    val lookupPc  = Input(Vec(n, UInt(32.W)))
    val lookupEn  = Input(Vec(n, Bool()))
    val hit       = Output(Vec(n, Bool()))
    val target    = Output(Vec(n, UInt(32.W)))
    val isCond    = Output(Vec(n, Bool()))
    val predTaken = Output(Vec(n, Bool())) // raw PHT MSB (ignore if !hit || !isCond)
    val phtPrev   = Output(Vec(n, UInt(2.W)))
    val phtIdx    = Output(Vec(n, UInt(c.phtIdxBits.W)))
    val ghOut     = Output(UInt(c.historyBits.W))
    val ghSpecValid = Input(Bool())
    val ghSpecTaken = Input(Bool())
    val ghRestore   = Input(Valid(UInt(c.historyBits.W)))
    val updValid   = Input(Bool())
    val updPc      = Input(UInt(32.W))
    val updTarget  = Input(UInt(32.W))
    val updTaken   = Input(Bool())
    val updIsCond  = Input(Bool())
    val updPhtIdx  = Input(UInt(c.phtIdxBits.W))
    val updPhtPrev = Input(UInt(2.W))
  })

  val pht = RegInit(VecInit(Seq.fill(c.phtEntries)(2.U(2.W))))
  val gh  = RegInit(0.U(c.historyBits.W))
  val btb = RegInit(VecInit(Seq.fill(c.btbEntries)(0.U.asTypeOf(new BtbEntry))))

  def btbIndex(pc: UInt): UInt = pc(11, 2)
  def btbTag(pc: UInt): UInt   = pc(11 + c.btbTagBits, 12)

  io.ghOut := gh
  when(io.ghRestore.valid) {
    gh := io.ghRestore.bits
  }.elsewhen(io.ghSpecValid) {
    gh := Cat(gh(c.historyBits - 2, 0), io.ghSpecTaken.asUInt)
  }

  for (i <- 0 until n) {
    val pc  = io.lookupPc(i)
    val idx = Gshare.index(pc, gh, c.historyBits)
    val ctr = pht(idx)
    val bi  = btbIndex(pc)
    val e   = btb(bi)
    val hit = e.valid && e.tag === btbTag(pc)
    io.hit(i)       := hit && io.lookupEn(i)
    io.isCond(i)    := e.isCond
    io.target(i)    := Cat(pc(31, c.btbTargetBits), e.target)
    io.predTaken(i) := ctr(1)
    io.phtPrev(i)   := ctr
    io.phtIdx(i)    := idx
  }

  when(io.updValid && io.updIsCond) {
    val next = Mux(
      io.updTaken,
      Mux(io.updPhtPrev === 3.U, 3.U, io.updPhtPrev + 1.U),
      Mux(io.updPhtPrev === 0.U, 0.U, io.updPhtPrev - 1.U)
    )
    pht(io.updPhtIdx) := next
  }
  when(io.updValid && io.updTaken) {
    val uidx = btbIndex(io.updPc)
    val ne   = Wire(new BtbEntry)
    ne.valid  := true.B
    ne.tag    := btbTag(io.updPc)
    ne.target := io.updTarget(c.btbTargetBits - 1, 0)
    ne.isCond := io.updIsCond
    btb(uidx) := ne
  }
}
