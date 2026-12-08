// SPDX-License-Identifier: MIT
package ooo.rename

import chisel3._
import chisel3.util._
import ooo.common.CommitRecord
import ooo.config.CoreConfig

/** Architectural (committed) arch→phys map. Updated only on commit. */
class CommitMap(implicit c: CoreConfig) extends Module {
  val io = IO(new Bundle {
    val commit = Input(Vec(c.commitWidth, Valid(new CommitRecord)))
    val lrd    = Input(Vec(c.commitWidth, UInt(5.W))) // arch dest for each commit slot
    val map    = Output(Vec(c.archRegs, UInt(c.prfIdxBits.W)))
  })

  val map = RegInit(VecInit.tabulate(c.archRegs)(i => i.U(c.prfIdxBits.W)))
  io.map := map

  for (i <- 0 until c.commitWidth) {
    when(io.commit(i).valid && io.lrd(i) =/= 0.U && io.commit(i).bits.freeStale) {
      map(io.lrd(i)) := io.commit(i).bits.prd
    }
  }
}
