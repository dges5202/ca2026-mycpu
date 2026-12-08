// SPDX-License-Identifier: MIT
package ooo.rename

import chisel3._
import chisel3.util._
import ooo.common.{CommitRecord, MicroOp, UndoRecord}
import ooo.config.CoreConfig

/** Rename + freelist + commit-map updates from ROB retire. */
class RenameStage(implicit c: CoreConfig) extends Module {
  val io = IO(new Bundle {
    val in     = Input(Vec(c.renameWidth, new MicroOp))
    val out    = Output(Vec(c.renameWidth, new MicroOp))
    val ready  = Output(Bool())
    val stall  = Input(Bool())
    val undo   = Input(Vec(c.renameWidth, new UndoRecord))
    val commit = Input(Vec(c.commitWidth, Valid(new CommitRecord)))
  })

  val freeList  = Module(new FreeList)
  val rat       = Module(new RenameMap)
  val commitMap = Module(new CommitMap)

  val wantAlloc = VecInit(io.in.map(u => u.valid && u.hasRd))
  freeList.io.allocReq := wantAlloc
  for (i <- 0 until c.commitWidth) {
    freeList.io.freeFire(i) := io.commit(i).valid && io.commit(i).bits.freeStale
    freeList.io.freePrd(i)  := io.commit(i).bits.stalePrd
  }
  for (i <- 0 until c.renameWidth) {
    freeList.io.restorePush(i).valid := io.undo(i).valid && io.undo(i).prd =/= 0.U
    freeList.io.restorePush(i).bits  := io.undo(i).prd
  }

  io.ready := freeList.io.allocOk || !wantAlloc.asUInt.orR
  val doIt = io.ready && !io.stall
  freeList.io.commit := doIt && wantAlloc.asUInt.orR

  val doAlloc = VecInit(wantAlloc.map(_ && doIt))
  rat.io.remapFire := doAlloc
  for (i <- 0 until c.renameWidth) {
    rat.io.lrd(i)      := io.in(i).lrd
    rat.io.prd(i)      := freeList.io.allocPrd(i)
    rat.io.lrs1(i)     := io.in(i).lrs1
    rat.io.lrs2(i)     := io.in(i).lrs2
    rat.io.undoFire(i) := io.undo(i).valid
    rat.io.undoLrd(i)  := io.undo(i).lrd
    rat.io.undoPrd(i)  := io.undo(i).stalePrd
  }

  commitMap.io.commit := io.commit
  for (i <- 0 until c.commitWidth) {
    commitMap.io.lrd(i) := io.commit(i).bits.lrd
  }

  for (i <- 0 until c.renameWidth) {
    val o = Wire(new MicroOp)
    o := io.in(i)
    o.prs1     := rat.io.prs1(i)
    o.prs2     := rat.io.prs2(i)
    o.prd      := Mux(io.in(i).hasRd, freeList.io.allocPrd(i), 0.U)
    o.stalePrd := rat.io.stalePrd(i)
    o.valid    := io.in(i).valid && doIt
    io.out(i)  := o
  }
}
