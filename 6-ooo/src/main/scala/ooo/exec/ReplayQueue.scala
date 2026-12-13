// SPDX-License-Identifier: MIT
package ooo.exec

import chisel3._
import chisel3.util._
import ooo.common.{AgeTag, MicroOp}
import ooo.config.CoreConfig

/** Load-miss replay (D-011 / D-078 / ADR-0005).
  *
  * A tracked load issued at cycle t wakes dependents speculatively at t+1. A miss is known at t+2
  * (`missValid`, registered in Core) and the IQ issues nothing at t+2, so the uops that may have
  * consumed a wrong value are exactly those issued at t+1 that are younger than the load. They are
  * kept here for one cycle (`last`) and exposed as `suspects` on the miss cycle, then re-enqueued
  * into the IQ from `drain` at up to `renameWidth` per cycle. Flushed uops are dropped.
  */
class ReplayQueue(implicit c: CoreConfig) extends Module {
  require(c.replayEntries >= c.renameWidth + 2)
  private val n       = c.replayEntries
  private val idxBits = log2Ceil(n)

  val io = IO(new Bundle {
    val push            = Input(Vec(2, Valid(new MicroOp)))
    val flush           = Input(Valid(UInt(c.robTagBits.W)))
    val missValid       = Input(Bool())
    val missTag         = Input(UInt(c.robTagBits.W))
    val suspects        = Output(Vec(2, Valid(new MicroOp)))
    val deq             = Output(Vec(c.renameWidth, Valid(new MicroOp)))
    val deqReady        = Input(Bool())
    val busy            = Output(Bool())
    /** Fewer than two free drain slots: the core must not issue (a miss could add two). */
    val almostFull      = Output(Bool())
    val replayFireCount = Output(UInt(2.W))
  })

  def killed(tag: UInt): Bool =
    io.flush.valid && AgeTag.isOlder(io.flush.bits, tag, c.robTagBits)

  def wrapAdd(a: UInt, b: UInt): UInt = {
    val s = a +& b
    Mux(s >= n.U, s - n.U, s)(idxBits - 1, 0)
  }

  // ---- uops issued in the previous cycle ----
  val last  = Reg(Vec(2, new MicroOp))
  val lastV = RegInit(VecInit(Seq.fill(2)(false.B)))
  for (p <- 0 until 2) {
    last(p)  := io.push(p).bits
    lastV(p) := io.push(p).valid && !killed(io.push(p).bits.robTag)
  }

  for (p <- 0 until 2) {
    io.suspects(p).valid :=
      io.missValid && lastV(p) && AgeTag.isOlder(io.missTag, last(p).robTag, c.robTagBits) &&
        !killed(last(p).robTag)
    io.suspects(p).bits := last(p)
  }
  io.replayFireCount := PopCount(io.suspects.map(_.valid))

  // ---- drain FIFO (circular, per-entry valid so flushes can drop entries in place) ----
  val dq    = Reg(Vec(n, new MicroOp))
  val dv    = RegInit(VecInit(Seq.fill(n)(false.B)))
  val head  = RegInit(0.U(idxBits.W))
  val count = RegInit(0.U(log2Ceil(n + 1).W))

  io.busy       := count =/= 0.U
  io.almostFull := count > (n - 2).U

  val nOut = Mux(io.deqReady, Mux(count < c.renameWidth.U, count, c.renameWidth.U), 0.U)
  for (k <- 0 until c.renameWidth) {
    val idx = wrapAdd(head, k.U)
    io.deq(k).valid := io.deqReady && (k.U < count) && dv(idx) && !killed(dq(idx).robTag)
    io.deq(k).bits  := dq(idx)
  }

  for (i <- 0 until n) {
    when(dv(i) && killed(dq(i).robTag)) {
      dv(i) := false.B
    }
  }
  for (k <- 0 until c.renameWidth) {
    when(k.U < nOut) {
      dv(wrapAdd(head, k.U)) := false.B
    }
  }

  val tail = wrapAdd(head, count)
  var off  = 0.U(2.W)
  for (p <- 0 until 2) {
    when(io.suspects(p).valid) {
      val idx = wrapAdd(tail, off)
      dq(idx) := io.suspects(p).bits
      dv(idx) := true.B
    }
    off = off + io.suspects(p).valid.asUInt
  }

  head  := wrapAdd(head, nOut)
  count := count - nOut + io.replayFireCount
}
