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
    val nextPcFire = Input(Vec(n, UInt(32.W))) // `lookupPc` in the next cycle with `lookupFire`
    val nextPcHold = Input(Vec(n, UInt(32.W))) // and without
    val slotPc     = Input(Vec(n, UInt(32.W))) // `lookupPc` in the next cycle without `lineKeep`
    val lineKeep   = Input(Bool())             // a new line comes to fetch in the next cycle
    val lookupFire = Input(Bool()) // the group leaves fetch this cycle: shift the history once
    val lineValid  = Input(Vec(n, Bool())) // slots of the line before the fetch kills (`ghShiftAfterJump`)
    val ifStallPrev = Input(Bool())         // the group in IF was held last cycle (RSD `regStall`)
    val ghRestoreShift = Input(Bool())      // `ghRestore` is an EX mispredict (`ghShiftOnRestore`)
    val predValid  = Output(Vec(n, Bool()))
    val predTaken  = Output(Vec(n, Bool()))
    val predTakenRaw = Output(Vec(n, Bool())) // `predTaken` without `lookupEn`
    val predTarget = Output(Vec(n, UInt(32.W)))
    val isCond     = Output(Vec(n, Bool()))
    val phtPrev    = Output(Vec(n, UInt(2.W)))
    val phtIdx     = Output(Vec(n, UInt(c.phtIdxBits.W)))
    val ghSnap     = Output(Vec(n, UInt(c.historyBits.W))) // the history each slot was looked up with
    val rasPeek    = Output(UInt(32.W))
    val rasSnap    = Output(new RasSnapshot)
    val ghRestore  = Input(Valid(UInt(c.historyBits.W)))
    val rasRestore = Input(Valid(new RasSnapshot))
    val rasPush    = Input(Valid(UInt(32.W)))
    val rasPop     = Input(Bool())
    val upd        = Input(Vec(c.intIssueWidth, Valid(new BrResult)))
    val ready      = Output(Bool()) // the tables are set after reset
  })

  val tables = Module(new BpTables)
  val ras    = Module(new Ras)

  io.ready := tables.io.ready
  tables.io.lookupPc := io.lookupPc
  tables.io.lookupEn := io.lookupEn
  tables.io.nextPcFire := io.nextPcFire
  tables.io.nextPcHold := io.nextPcHold
  tables.io.lookupFire := io.lookupFire
  tables.io.slotPc     := io.slotPc
  tables.io.lineKeep   := io.lineKeep

  for (i <- 0 until n) {
    io.predValid(i)  := tables.io.hit(i)
    io.isCond(i)     := tables.io.isCond(i)
    io.predTarget(i) := tables.io.target(i)
    io.predTaken(i)  := tables.io.hit(i) &&
      Mux(tables.io.isCond(i) || c.gateUncondByPht.B, tables.io.predTaken(i), true.B)
    io.predTakenRaw(i) := tables.io.rawHit(i) &&
      Mux(tables.io.isCond(i) || c.gateUncondByPht.B, tables.io.predTaken(i), true.B)
    io.phtPrev(i) := tables.io.phtPrev(i)
    io.phtIdx(i)  := tables.io.phtIdx(i)
  }
  io.ghSnap        := tables.io.slotGh
  io.rasPeek       := ras.io.peek
  io.rasSnap.stack := ras.io.snapshot
  io.rasSnap.sp    := ras.io.sp

  // History as RSD `Gshare`: each BTB-hit conditional slot shifts in its predicted direction, up to and
  // including the first one predicted taken. With `ghShiftAfterJump` the slots are the line's, as RSD's IF
  // lanes, so a slot after a predicted-taken jump shifts too.
  private def shifts(i: Int): Bool =
    (if (c.ghShiftAfterJump) io.lineValid(i) && tables.io.rawHit(i) else tables.io.hit(i)) && tables.io.isCond(i)
  // For the history of slot i the slots before it are taken as valid: when slot i is valid they are all valid (a group
  // has no holes), and when it is not, its prediction is not used. So the I$ hit of a second line is not on the path
  // from the history to the table index and back to the next fetch address.
  private def shiftsIfValid(i: Int): Bool =
    (if (c.ghShiftAfterJump) tables.io.rawHit(i) else tables.io.hit(i)) && tables.io.isCond(i)
  for (i <- 0 until n)
    tables.io.earlier(i) := (if (c.ghPerSlot && i > 0) PopCount(VecInit((0 until i).map(shiftsIfValid))) else 0.U)
  def shifted(from: UInt): (UInt, Bool) = {
    var g    = from
    var any  = false.B
    var stop = false.B
    for (i <- 0 until n) {
      val sh = shifts(i) && !stop
      g = Mux(sh, Cat(g(c.historyBits - 2, 0), tables.io.predTaken(i).asUInt), g)
      any = any || sh
      stop = stop || (sh && tables.io.predTaken(i))
    }
    (g, any)
  }
  val (g, any) = shifted(tables.io.ghOut)
  tables.io.ghSpecValid := io.lookupFire && any
  tables.io.ghSpecAny   := any
  tables.io.ghSpecNext  := g
  // RSD restores the history at the mispredicted branch's WB and redirects fetch one cycle later; the group
  // in IF in between shifts the restored history (if IF was not held the cycle before).
  val (gr, anyR) = shifted(io.ghRestore.bits)
  tables.io.ghRestore.valid := io.ghRestore.valid
  tables.io.ghRestore.bits := Mux(
    (c.ghShiftOnRestore.B && io.ghRestoreShift && !io.ifStallPrev && anyR),
    gr,
    io.ghRestore.bits
  )
  tables.io.upd         := io.upd

  ras.io.push    := io.rasPush
  ras.io.pop     := io.rasPop
  ras.io.restore.valid := io.rasRestore.valid
  ras.io.restore.bits.stack := io.rasRestore.bits.stack
  ras.io.restore.bits.sp    := io.rasRestore.bits.sp
}
