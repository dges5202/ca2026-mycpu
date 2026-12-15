// SPDX-License-Identifier: MIT
package ooo.exec

import chisel3._
import chisel3.util._
import ooo.common.AgeTag
import ooo.config.CoreConfig

class DivReq(implicit c: CoreConfig) extends Bundle {
  val robTag = UInt(c.robTagBits.W)
  val prd    = UInt(c.prfIdxBits.W)
  val hasRd  = Bool()
  val op     = UInt(2.W) // funct3[1:0]: 0=DIV 1=DIVU 2=REM 3=REMU
  val a      = UInt(32.W)
  val b      = UInt(32.W)
}

class DivResp(implicit c: CoreConfig) extends Bundle {
  val robTag = UInt(c.robTagBits.W)
  val prd    = UInt(c.prfIdxBits.W)
  val hasRd  = Bool()
  val data   = UInt(32.W)
}

/** The handshake of both dividers (D-081): [[Divider]] and [[IterDivider]]. */
class DivIO(implicit c: CoreConfig) extends Bundle {
  val req      = Flipped(Decoupled(new DivReq))
  val flushTag = Input(Valid(UInt(c.robTagBits.W)))
  val resp     = Output(Valid(new DivResp))
}

abstract class DivUnit(implicit c: CoreConfig) extends Module {
  val io = IO(new DivIO)
}

object DivUnit {

  /** `divEarlyOut` selects the divider: early termination (D-059, `RsdMatched`, D-083) or T2's (D-081). */
  def apply()(implicit c: CoreConfig): DivUnit = if (c.divEarlyOut) new Divider else new IterDivider
}

object DivState extends ChiselEnum {
  val Idle, Setup, Iterate, Finish = Value
}

/** Early-termination (aligned) divider, D-059 / D-061.
  *
  * Restoring radix-2 division, one quotient bit per cycle. In the setup cycle the magnitudes are
  * taken and the leading zeros are skipped: with `s = bitlen(|x|) - bitlen(|y|)` only `s + 1`
  * iterations are needed. Divide-by-zero, signed overflow and `|x| < |y|` finish in the setup cycle.
  *
  * Timing (`fire` in cycle 0): the response is visible in cycle 2 for special / `|x| < |y|` cases,
  * otherwise in cycle `3 + s` (so 2..34). The result is written to the PRF and ROB by the caller.
  *
  * Handshake: `req.ready` is high only when idle. A request accepted in a cycle with a flush that
  * kills it is dropped. A flush that kills the request in progress abandons it: no response.
  * `req.ready` does not depend on `flushTag` (no combinational loop with the issue select).
  */
class Divider(implicit c: CoreConfig) extends DivUnit {

  val state  = RegInit(DivState.Idle)
  val rq     = Reg(new DivReq)
  val xm     = Reg(UInt(32.W)) // dividend magnitude
  val ym     = Reg(UInt(32.W)) // divisor magnitude
  val rem    = Reg(UInt(33.W)) // partial remainder (< 2 * ym); final remainder / special result
  val quo    = Reg(UInt(32.W)) // quotient magnitude / special result
  val bitIdx = Reg(UInt(5.W))  // quotient bit produced in the current iteration
  val negRes = Reg(Bool())     // negate the magnitude result (signed ops)

  val isSigned = rq.op === 0.U || rq.op === 2.U
  val wantRem  = rq.op(1)

  // Operand magnitudes and special cases (use the request operands, which are held in `rq`).
  val aNeg     = isSigned && rq.a(31)
  val bNeg     = isSigned && rq.b(31)
  val xmC      = Mux(aNeg, 0.U - rq.a, rq.a)
  val ymC      = Mux(bNeg, 0.U - rq.b, rq.b)
  val divZero  = rq.b === 0.U
  val overflow = isSigned && rq.a === "h80000000".U && rq.b === "hffffffff".U
  val special  = divZero || overflow
  val lessThan = xmC < ymC

  // Leading-zero count of a non-zero value (index of its most significant one, from the top).
  def clz(v: UInt): UInt = PriorityEncoder(Reverse(v))
  val shift = clz(ymC) - clz(xmC) // bitlen(|x|) - bitlen(|y|), valid when |x| >= |y| != 0

  val killRunning = io.flushTag.valid && AgeTag.isOlder(io.flushTag.bits, rq.robTag, c.robTagBits)
  val acceptKilled =
    io.flushTag.valid && AgeTag.isOlder(io.flushTag.bits, io.req.bits.robTag, c.robTagBits)

  io.req.ready := state === DivState.Idle
  when(io.req.fire) {
    rq := io.req.bits
  }

  val ymZ = 0.U(1.W) ## ym
  // one restoring step with the quotient bit at `bitIdx`
  val fits = rem >= ymZ
  val diff = rem - ymZ
  val step = Mux(fits, diff, rem)

  switch(state) {
    is(DivState.Idle) {
      when(io.req.fire && !acceptKilled) {
        state := DivState.Setup
      }
    }
    is(DivState.Setup) {
      xm     := xmC
      ym     := ymC
      negRes := Mux(wantRem, aNeg, aNeg ^ bNeg)
      when(killRunning) {
        state := DivState.Idle
      }.elsewhen(special) {
        quo    := Mux(divZero, "hffffffff".U(32.W), rq.a)
        rem    := Mux(divZero, 0.U(1.W) ## rq.a, 0.U(33.W))
        negRes := false.B
        state  := DivState.Finish
      }.elsewhen(lessThan) {
        quo   := 0.U
        rem   := 0.U(1.W) ## xmC
        state := DivState.Finish
      }.otherwise {
        quo    := 0.U
        rem    := 0.U(1.W) ## (xmC >> shift)
        bitIdx := shift
        state  := DivState.Iterate
      }
    }
    is(DivState.Iterate) {
      when(killRunning) {
        state := DivState.Idle
      }.otherwise {
        quo := quo.bitSet(bitIdx, fits)
        when(bitIdx === 0.U) {
          rem   := step
          state := DivState.Finish
        }.otherwise {
          rem    := Cat(step(31, 0), xm(bitIdx - 1.U))
          bitIdx := bitIdx - 1.U
        }
      }
    }
    is(DivState.Finish) {
      state := DivState.Idle
    }
  }

  val mag = Mux(wantRem, rem(31, 0), quo)
  io.resp.valid       := state === DivState.Finish && !killRunning
  io.resp.bits.robTag := rq.robTag
  io.resp.bits.prd    := rq.prd
  io.resp.bits.hasRd  := rq.hasRd
  io.resp.bits.data   := Mux(negRes, 0.U - mag, mag)
}
