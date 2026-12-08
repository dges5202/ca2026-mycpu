// SPDX-License-Identifier: MIT
package ooo.frontend

import chisel3._
import chisel3.util._
import ooo.common.MemPort

/** Combinational word ROM for ChiselSim (latency 0). Address word-aligned. */
class IdealIMem(words: Seq[BigInt], base: BigInt = 0x1000) extends Module {
  val io = IO(Flipped(new MemPort))

  val rom     = VecInit(words.map(_.U(32.W)))
  val idxFull = (io.req.bits.addr - base.U) >> 2
  val idxW    = log2Ceil(words.length max 2)
  val idx     = idxFull(idxW - 1, 0)
  val inRange = io.req.bits.addr >= base.U && idxFull < words.length.U

  io.req.ready           := true.B
  io.resp.valid          := io.req.fire
  io.resp.bits.rdata     := Mux(inRange, rom(idx), 0.U)
  io.resp.bits.fault     := io.req.fire && !inRange
}
