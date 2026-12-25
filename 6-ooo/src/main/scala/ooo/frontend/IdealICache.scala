// SPDX-License-Identifier: MIT
package ooo.frontend

import chisel3._
import chisel3.util._
import ooo.common.LineMemPort
import ooo.config.CoreConfig
import ooo.mem.MemInit

/** I$ model that always hits: answers in the cycle of the request, with the line in the next one, as [[ICache]]. Word ROM addressed from `base`.
  *
  * With `loadWords` > 0 (D-095), a memory of that many words instead, empty after reset, that `init` fills
  * (two words a write); a fetch past the last word written faults, as past the end of the ROM.
  */
class IdealICache(words: Seq[BigInt], base: BigInt = 0x1000, loadWords: Int = 0)(implicit c: CoreConfig)
    extends Module {
  val lineBytes = c.icacheLineBytes
  val wpl       = c.wordsPerLine
  val io        = IO(Flipped(new LineMemPort(lineBytes, c.fetchMaxLines, c.icacheWays)))
  val init      = IO(Flipped(Valid(new MemInit)))
  require(loadWords == 0 || (isPow2(loadWords) && words.isEmpty))

  val nWords   = if (loadWords > 0) loadWords else words.length
  val idxBits  = log2Ceil(nWords max 2)
  val rom      = if (loadWords > 0) RegInit(VecInit(Seq.fill(loadWords)(0.U(32.W)))) else VecInit(words.map(_.U(32.W)))
  val len      = if (loadWords > 0) RegInit(0.U((idxBits + 1).W)) else nWords.U((idxBits + 1).W)
  if (loadWords > 0) {
    when(init.valid) {
      val w = ((init.bits.addr - base.U) >> 2)(idxBits - 1, 0) & ~1.U(idxBits.W)
      rom(w)       := init.bits.data(31, 0)
      rom(w + 1.U) := init.bits.data(63, 32)
      when(w +& 2.U > len)(len := w +& 2.U)
    }
  }
  val lineAddr = Cat(io.req.bits.addr(31, c.lineOffsetBits), 0.U(c.lineOffsetBits.W))
  val baseWord = (lineAddr - base.U) >> 2
  val inRange  = lineAddr >= base.U && (baseWord + (wpl - 1).U) < len

  val chunks = Wire(Vec(wpl, UInt(32.W)))
  for (i <- 0 until wpl) {
    val wi = (baseWord + i.U).asUInt
    chunks(i) := Mux(inRange && wi < len, rom(wi(idxBits - 1, 0)), 0.U)
  }
  val lineBits = chunks.asUInt

  io.req.ready       := true.B
  io.resp.valid      := io.req.fire
  io.resp.bits.data  := RegNext(lineBits)
  io.resp.bits.fault := io.req.fire && !inRange
  io.resp.bits.serial := Fetch.serialBits(io.resp.bits.data, wpl)
  io.hit             := true.B
  for (o <- io.opts.flatten) { o.valid := false.B; o.bits := 0.U }
  io.opts(0)(0).valid := true.B
  io.opts(0)(0).bits  := io.resp.bits.serial
  for (k <- 0 until c.fetchMaxLines - 1) {
    val first = baseWord + ((k + 1) * wpl).U
    io.more(k)     := RegNext(inRange && (first + (wpl - 1).U) < len)
    io.moreData(k) := RegNext(VecInit((0 until wpl).map(i => rom((first + i.U)(idxBits - 1, 0)))).asUInt)
    io.moreSerial(k) := Fetch.serialBits(io.moreData(k), wpl)
    io.opts(k + 1)(0).valid := io.more(k)
    io.opts(k + 1)(0).bits  := io.moreSerial(k)
  }
}
