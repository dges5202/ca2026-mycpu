// SPDX-License-Identifier: MIT
package ooo.exec

import chisel3._
import chisel3.util._
import ooo.common.AgeTag
import ooo.config.CoreConfig

/** T2's iterative divider (Lab 3 `mycpu.rv32im.Divider`, the 34-cycle option), behind the handshake of
  * [[Divider]], for the comparison of D-081 (PROGRESS item 02). Selected by `divEarlyOut = false`.
  *
  * The datapath is T2's: a setup cycle (magnitudes, sign of the result), 32 iterations of restoring
  * division, one quotient bit each, and a cycle that fixes the sign and gives the response. Division
  * by zero and the signed overflow do not iterate: they answer in the setup cycle.
  *
  * Timing (`fire` in cycle 0): the response is in cycle 1 for the two special cases, otherwise in cycle 34.
  *
  * Differences from T2: the request also carries `robTag`, `prd` and `hasRd`, returned with the
  * response. T2's `kill` is replaced by the flush of [[Divider]]: a request accepted in a cycle with a
  * flush that kills it is dropped, and a flush that kills the request in progress abandons it, with no
  * response. `req.ready` does not depend on the flush (T2's does); there is no `busy` output (`req.ready`
  * is low exactly when busy); no two-cycle option and no mutant.
  */
class IterDivider(implicit c: CoreConfig) extends DivUnit {
  val state = RegInit(DivState.Idle)
  val rq    = Reg(new DivReq)
  // As in T2: `x` and `y` hold the operands until the setup cycle and their magnitudes after it;
  // while iterating, `x` gives up the dividend's bits at the top and takes the quotient's at the bottom.
  val x         = Reg(UInt(32.W))
  val y         = Reg(UInt(32.W))
  val remainder = Reg(UInt(32.W))
  val count     = Reg(UInt(5.W)) // iterations done, modulo 32
  val negate    = Reg(Bool())

  val isSigned = rq.op === 0.U || rq.op === 2.U
  val wantRem  = rq.op(1)

  val killRunning = io.flushTag.valid && AgeTag.isOlder(io.flushTag.bits, rq.robTag, c.robTagBits)
  val acceptKilled =
    io.flushTag.valid && AgeTag.isOlder(io.flushTag.bits, io.req.bits.robTag, c.robTagBits)

  io.req.ready := state === DivState.Idle
  when(io.req.fire) {
    rq := io.req.bits
    x  := io.req.bits.a
    y  := io.req.bits.b
  }

  // Special cases, read in the setup cycle while `x` and `y` are still the operands.
  val divZero       = y === 0.U
  val overflow      = isSigned && x === "h80000000".U && y === "hffffffff".U
  val special       = divZero || overflow
  val specialResult = Mux(wantRem, Mux(overflow, 0.U(32.W), x), Mux(overflow, x, "hffffffff".U(32.W)))

  // One restoring step.
  val partial = Cat(remainder, x(31))
  val fits    = partial >= (0.U(1.W) ## y)
  val next    = Mux(fits, partial - (0.U(1.W) ## y), partial)

  switch(state) {
    is(DivState.Idle) {
      when(io.req.fire && !acceptKilled) {
        state := DivState.Setup
      }
    }
    is(DivState.Setup) {
      remainder := 0.U
      count     := 0.U
      x         := Mux(isSigned && x(31), 0.U - x, x)
      y         := Mux(isSigned && y(31), 0.U - y, y)
      negate    := isSigned && Mux(wantRem, x(31), x(31) ^ y(31))
      state     := Mux(killRunning || special, DivState.Idle, DivState.Iterate)
    }
    is(DivState.Iterate) {
      remainder := next(31, 0)
      x         := Cat(x(30, 0), fits)
      count     := count + 1.U
      when(killRunning) {
        state := DivState.Idle
      }.elsewhen(count === 31.U) {
        state := DivState.Finish
      }
    }
    is(DivState.Finish) {
      state := DivState.Idle
    }
  }

  val mag = Mux(wantRem, remainder, x)
  io.resp.valid       := !killRunning && ((state === DivState.Setup && special) || state === DivState.Finish)
  io.resp.bits.robTag := rq.robTag
  io.resp.bits.prd    := rq.prd
  io.resp.bits.hasRd  := rq.hasRd
  io.resp.bits.data   := Mux(state === DivState.Setup, specialResult, Mux(negate, 0.U - mag, mag))
}
