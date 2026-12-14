// SPDX-License-Identifier: MIT
package ooo.frontend

import chisel3._
import chisel3.util._
import ooo.common.RasSnapshot
import ooo.config.CoreConfig

/** Fetch-time BTB + gshare (`fetchWidth` lookups) + RAS. */
class BranchPredictor(implicit c: CoreConfig) extends Module {
  val n = c.fetchWidth

  val io = IO(new Bundle {
    val lookupPc   = Input(Vec(n, UInt(32.W)))
    val lookupEn   = Input(Vec(n, Bool()))
    val lookupFire = Input(Bool()) // the group leaves fetch this cycle: shift the history once
    val predValid  = Output(Vec(n, Bool()))
    val predTaken  = Output(Vec(n, Bool()))
    val predTarget = Output(Vec(n, UInt(32.W)))
    val isCond     = Output(Vec(n, Bool()))
    val phtPrev    = Output(Vec(n, UInt(2.W)))
    val phtIdx     = Output(Vec(n, UInt(c.phtIdxBits.W)))
    val ghSnap     = Output(UInt(c.historyBits.W))
    val rasPeek    = Output(UInt(32.W))
    val rasSnap    = Output(new RasSnapshot)
    val ghRestore  = Input(Valid(UInt(c.historyBits.W)))
    val rasRestore = Input(Valid(new RasSnapshot))
    val rasPush    = Input(Valid(UInt(32.W)))
    val rasPop     = Input(Bool())
    val updValid   = Input(Bool())
    val updPc      = Input(UInt(32.W))
    val updTarget  = Input(UInt(32.W))
    val updTaken   = Input(Bool())
    val updIsCond  = Input(Bool())
    val updPhtIdx  = Input(UInt(c.phtIdxBits.W))
    val updPhtPrev = Input(UInt(2.W))
  })

  val tables = Module(new BpTables)
  val ras    = Module(new Ras)

  tables.io.lookupPc := io.lookupPc
  tables.io.lookupEn := io.lookupEn

  for (i <- 0 until n) {
    io.predValid(i)  := tables.io.hit(i)
    io.isCond(i)     := tables.io.isCond(i)
    io.predTarget(i) := tables.io.target(i)
    io.predTaken(i)  := tables.io.hit(i) &&
      Mux(tables.io.isCond(i), tables.io.predTaken(i), true.B)
    io.phtPrev(i) := tables.io.phtPrev(i)
    io.phtIdx(i)  := tables.io.phtIdx(i)
  }
  io.ghSnap        := tables.io.ghOut
  io.rasPeek       := ras.io.peek
  io.rasSnap.stack := ras.io.snapshot
  io.rasSnap.sp    := ras.io.sp

  val specOh = VecInit((0 until n).map { i =>
    val olderCond = (0 until i)
      .map(j => tables.io.hit(j) && tables.io.isCond(j))
      .foldLeft(false.B)(_ || _)
    tables.io.hit(i) && tables.io.isCond(i) && !olderCond
  })
  tables.io.ghSpecValid := io.lookupFire && specOh.asUInt.orR
  tables.io.ghSpecTaken := Mux1H(specOh, tables.io.predTaken)
  tables.io.ghRestore   := io.ghRestore
  tables.io.updValid    := io.updValid
  tables.io.updPc       := io.updPc
  tables.io.updTarget   := io.updTarget
  tables.io.updTaken    := io.updTaken
  tables.io.updIsCond   := io.updIsCond
  tables.io.updPhtIdx   := io.updPhtIdx
  tables.io.updPhtPrev  := io.updPhtPrev

  ras.io.push    := io.rasPush
  ras.io.pop     := io.rasPop
  ras.io.restore.valid := io.rasRestore.valid
  ras.io.restore.bits.stack := io.rasRestore.bits.stack
  ras.io.restore.bits.sp    := io.rasRestore.bits.sp
}
