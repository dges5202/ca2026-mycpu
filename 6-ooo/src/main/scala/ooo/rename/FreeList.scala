// SPDX-License-Identifier: MIT
package ooo.rename

import chisel3._
import chisel3.util._
import ooo.config.CoreConfig

/** Physical register free list. Arch regs start mapped 1:1; free pool is physRegs[archRegs..).
  * x0 is never free. Tag selection is combinational; `commit` applies the pop.
  */
class FreeList(implicit c: CoreConfig) extends Module {
  require(c.physRegs - c.archRegs >= c.renameWidth)

  val io = IO(new Bundle {
    val allocReq    = Input(Vec(c.renameWidth, Bool()))
    val commit      = Input(Bool()) // apply pops for asserted allocReq
    val allocPrd    = Output(Vec(c.renameWidth, UInt(c.prfIdxBits.W)))
    val allocOk     = Output(Bool())
    val freeFire    = Input(Vec(c.commitWidth, Bool()))
    val freePrd     = Input(Vec(c.commitWidth, UInt(c.prfIdxBits.W)))
    val restorePush = Input(Vec(c.renameWidth, Valid(UInt(c.prfIdxBits.W))))
  })

  private val initMask: BigInt = {
    var m = BigInt(0)
    for (i <- c.archRegs until c.physRegs) m |= (BigInt(1) << i)
    m
  }
  val freeBits = RegInit(initMask.U(c.physRegs.W))

  var mask = freeBits
  for (i <- 0 until c.commitWidth) {
    mask = Mux(io.freeFire(i) && io.freePrd(i) =/= 0.U, mask | (1.U << io.freePrd(i)), mask)
  }
  for (i <- 0 until c.renameWidth) {
    mask = Mux(
      io.restorePush(i).valid && io.restorePush(i).bits =/= 0.U,
      mask | (1.U << io.restorePush(i).bits),
      mask
    )
  }

  val need = PopCount(io.allocReq.asUInt)
  io.allocOk := PopCount(mask) >= need

  val allocIdx = Wire(Vec(c.renameWidth, UInt(c.prfIdxBits.W)))
  var scan     = mask
  for (i <- 0 until c.renameWidth) {
    val idx = PriorityEncoder(scan)
    allocIdx(i) := idx
    scan = Mux(io.allocReq(i), scan & ~(1.U << idx), scan)
  }
  io.allocPrd := allocIdx

  when(io.commit) {
    freeBits := scan & ~1.U(c.physRegs.W)
  }.elsewhen(io.freeFire.asUInt.orR || io.restorePush.map(_.valid).reduce(_ || _)) {
    freeBits := mask & ~1.U(c.physRegs.W)
  }
}
