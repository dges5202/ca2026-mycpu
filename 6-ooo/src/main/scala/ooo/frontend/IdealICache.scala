// SPDX-License-Identifier: MIT
package ooo.frontend

import chisel3._
import chisel3.util._
import ooo.common.LineMemPort
import ooo.config.CoreConfig

/** Combinational I$ model: returns one line (latency 0). Word ROM addressed from `base`. */
class IdealICache(words: Seq[BigInt], base: BigInt = 0x1000)(implicit c: CoreConfig)
    extends Module {
  val lineBytes = c.icacheLineBytes
  val wpl       = c.wordsPerLine
  val io        = IO(Flipped(new LineMemPort(lineBytes)))

  val rom      = VecInit(words.map(_.U(32.W)))
  val lineAddr = Cat(io.req.bits.addr(31, c.lineOffsetBits), 0.U(c.lineOffsetBits.W))
  val baseWord = (lineAddr - base.U) >> 2
  val idxBits  = log2Ceil(words.length max 2)
  val inRange  = lineAddr >= base.U && (baseWord + (wpl - 1).U) < words.length.U

  val chunks = Wire(Vec(wpl, UInt(32.W)))
  for (i <- 0 until wpl) {
    val wi = (baseWord + i.U).asUInt
    chunks(i) := Mux(inRange && wi < words.length.U, rom(wi(idxBits - 1, 0)), 0.U)
  }
  val lineBits = chunks.asUInt

  io.req.ready       := true.B
  io.resp.valid      := io.req.fire
  io.resp.bits.data  := lineBits
  io.resp.bits.fault := io.req.fire && !inRange
}
