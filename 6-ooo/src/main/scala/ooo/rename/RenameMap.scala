// SPDX-License-Identifier: MIT
package ooo.rename

import chisel3._
import chisel3.util._
import ooo.config.CoreConfig

/** Speculative architectural → physical map (RAT). Slot i reads see writes from slots < i. */
class RenameMap(implicit c: CoreConfig) extends Module {
  val io = IO(new Bundle {
    val remapFire = Input(Vec(c.renameWidth, Bool()))
    val lrd       = Input(Vec(c.renameWidth, UInt(5.W)))
    val prd       = Input(Vec(c.renameWidth, UInt(c.prfIdxBits.W)))
    val stalePrd  = Output(Vec(c.renameWidth, UInt(c.prfIdxBits.W)))

    val lrs1      = Input(Vec(c.renameWidth, UInt(5.W)))
    val lrs2      = Input(Vec(c.renameWidth, UInt(5.W)))
    val prs1      = Output(Vec(c.renameWidth, UInt(c.prfIdxBits.W)))
    val prs2      = Output(Vec(c.renameWidth, UInt(c.prfIdxBits.W)))

    // Walk undo: restore arch → previous phys (ADR-0002)
    val undoFire  = Input(Vec(c.renameWidth, Bool()))
    val undoLrd   = Input(Vec(c.renameWidth, UInt(5.W)))
    val undoPrd   = Input(Vec(c.renameWidth, UInt(c.prfIdxBits.W)))
  })

  val map = RegInit(VecInit.tabulate(c.archRegs)(i => i.U(c.prfIdxBits.W)))

  // Speculative reads with intra-group bypass
  for (i <- 0 until c.renameWidth) {
    var r1 = map(io.lrs1(i))
    var r2 = map(io.lrs2(i))
    var st = map(io.lrd(i))
    for (j <- 0 until i) {
      val w = io.remapFire(j) && io.lrd(j) =/= 0.U
      r1 = Mux(w && io.lrd(j) === io.lrs1(i), io.prd(j), r1)
      r2 = Mux(w && io.lrd(j) === io.lrs2(i), io.prd(j), r2)
      st = Mux(w && io.lrd(j) === io.lrd(i), io.prd(j), st)
    }
    io.prs1(i)     := Mux(io.lrs1(i) === 0.U, 0.U, r1)
    io.prs2(i)     := Mux(io.lrs2(i) === 0.U, 0.U, r2)
    io.stalePrd(i) := Mux(io.lrd(i) === 0.U, 0.U, st)
  }

  for (i <- 0 until c.renameWidth) {
    when(io.remapFire(i) && io.lrd(i) =/= 0.U) {
      map(io.lrd(i)) := io.prd(i)
    }
    when(io.undoFire(i) && io.undoLrd(i) =/= 0.U) {
      map(io.undoLrd(i)) := io.undoPrd(i)
    }
  }
}
