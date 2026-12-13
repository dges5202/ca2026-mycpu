// SPDX-License-Identifier: MIT
package ooo.exec

import chisel3._
import chisel3.util._
import ooo.common.{AgeTag, MicroOp}
import ooo.config.CoreConfig

/** Issued-uop history for load-miss replay (D-011 / D-064 / ADR-0004).
  *
  * Packed history `0 .. histCount-1`. On miss, younger-than-load uops are
  * compacted into `drain` and re-enqueued to the IQ at up to `renameWidth`/cycle.
  */
class ReplayQueue(implicit c: CoreConfig) extends Module {
  require(c.replayEntries >= c.renameWidth)
  private val n = c.replayEntries

  val io = IO(new Bundle {
    val push              = Input(Vec(2, Valid(new MicroOp)))
    val missValid         = Input(Bool())
    val missTag           = Input(UInt(c.robTagBits.W))
    val deq               = Output(Vec(c.renameWidth, Valid(new MicroOp)))
    val deqReady          = Input(Bool())
    val busy              = Output(Bool())
    val replayFireCount   = Output(UInt(log2Ceil(n + 1).W))
  })

  val hist      = Reg(Vec(n, new MicroOp))
  val histCount = RegInit(0.U(log2Ceil(n + 1).W))

  val drain      = Reg(Vec(n, new MicroOp))
  val drainCount = RegInit(0.U(log2Ceil(n + 1).W))
  val drainHead  = RegInit(0.U(log2Ceil(n).W))

  val busy = drainCount =/= 0.U
  io.busy := busy

  when(!busy) {
    val p0   = io.push(0).valid
    val p1   = io.push(1).valid
    val base = histCount
    val idxBits = log2Ceil(n)
    when(p0 && base < n.U) {
      hist(base(idxBits - 1, 0)) := io.push(0).bits
    }
    when(p1) {
      val idx = Mux(p0, base + 1.U, base)
      when(idx < n.U) {
        hist(idx(idxBits - 1, 0)) := io.push(1).bits
      }
    }
    val nAdd = PopCount(VecInit(p0 && base < n.U, p1 && Mux(p0, base + 1.U, base) < n.U).asUInt)
    histCount := base + nAdd
  }

  val younger = VecInit((0 until n).map { i =>
    (i.U < histCount) && AgeTag.isOlder(io.missTag, hist(i).robTag, c.robTagBits)
  })
  val nYoung = PopCount(younger.asUInt)
  io.replayFireCount := Mux(io.missValid && !busy, nYoung, 0.U)

  when(io.missValid && !busy) {
    for (k <- 0 until n) {
      val matchK = VecInit((0 until n).map { i =>
        val loMask = if (i == 0) 0.U(n.W) else ((BigInt(1) << i) - 1).U(n.W)
        val rank   = PopCount(younger.asUInt & loMask)
        younger(i) && rank === k.U
      })
      when(k.U < nYoung) {
        drain(k) := Mux1H(matchK, hist)
      }
    }
    drainCount := nYoung
    drainHead  := 0.U
    histCount  := 0.U
  }

  for (k <- 0 until c.renameWidth) {
    val ok = busy && io.deqReady && (k.U < drainCount)
    io.deq(k).valid := ok
    io.deq(k).bits  := drain((drainHead + k.U)(log2Ceil(n) - 1, 0))
  }
  val nDeq = PopCount(VecInit((0 until c.renameWidth).map(k => io.deq(k).valid)).asUInt)
  when(busy && io.deqReady && nDeq =/= 0.U) {
    when(drainCount === nDeq) {
      drainHead  := 0.U
      drainCount := 0.U
    }.otherwise {
      drainHead  := drainHead + nDeq
      drainCount := drainCount - nDeq
    }
  }
}
