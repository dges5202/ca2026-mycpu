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

  /** `divEarlyOut` selects the divider: the RSD `QuickDivider` port (`RsdMatched`, D-096; was early termination, D-083) or T2's (D-081). */
  def apply()(implicit c: CoreConfig): DivUnit = if (c.divEarlyOut) new Divider else new IterDivider
}

object DivState extends ChiselEnum {
  val Idle, Setup, Iterate, Finish = Value
}

/* ---- DISABLED (D-096): the early-termination divider of D-059 / D-061 / D-083 ----------------------------------
 * Kept as a comment on purpose (student: 「先用註解先駐掉」); phase 2 (ablation) may bring it back as a
 * replacement module. `RsdMatched` now uses the port of RSD's `QuickDivider` below.
 *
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
 */

/** Port of RSD `QuickDivider` + `DividerUnit` (D-096): non-restoring radix-2 division on 33-bit values, one
  * quotient digit per cycle, the number of digits taken from the significant bits of the dividend only
  * (`CountSignificantBits`); the divisor does not shorten it. Divide by zero and signed overflow take the same
  * time as every other division.
  *
  * Phases as RSD: `FirstBit`, `Processing` (n - 1 cycles), `Compensating`, `Finished`. `fire` in cycle 0: the
  * response is visible in cycle `n + 2`, `n` = significant bits of the 33-bit dividend (1..33).
  *
  * Handshake as the former divider: `req.ready` only when idle; a request accepted in a cycle with a flush
  * that kills it is dropped; a flush that kills the request in progress abandons it (no response).
  */
object QdPhase extends ChiselEnum {
  val Finished, FirstBit, Processing, Compensating = Value
}

class Divider(implicit c: CoreConfig) extends DivUnit {
  private val W = 33

  val busy      = RegInit(false.B)
  val phase     = RegInit(QdPhase.Finished)
  val rq        = Reg(new DivReq)
  val regZ      = RegInit(0.U(W.W)) // dividend
  val regD      = RegInit(0.U(W.W)) // divisor
  val regQ      = RegInit(0.U(W.W)) // quotient digits
  val regR      = RegInit(0.U(W.W)) // partial remainder
  val regSigned = RegInit(false.B)
  val counter   = RegInit(0.U(6.W))

  val killRunning = io.flushTag.valid && AgeTag.isOlder(io.flushTag.bits, rq.robTag, c.robTagBits)
  val acceptKilled =
    io.flushTag.valid && AgeTag.isOlder(io.flushTag.bits, io.req.bits.robTag, c.robTagBits)

  /** RSD `CountSignificantBits`: 1 if all bits equal the sign bit, else (highest bit that differs) + 2. */
  private def countSignificantBits(x: UInt): UInt = {
    val diff = (0 until 32).map(i => x(W - 1) =/= x(i))
    PriorityMux((31 to 0 by -1).map(i => diff(i) -> (i + 2).U(6.W)) :+ (true.B -> 1.U(6.W)))
  }

  io.req.ready := !busy

  // Request: 33-bit operands, sign-extended for DIV / REM.
  val rqIn     = io.req.bits
  val inSigned = rqIn.op === 0.U || rqIn.op === 2.U
  val zIn      = Cat(Mux(inSigned, rqIn.a(31), false.B), rqIn.a)
  val dIn      = Cat(Mux(inSigned, rqIn.b(31), false.B), rqIn.b)

  // One digit: shift in the next dividend bit, add or subtract the divisor depending on the signs.
  val bitIn   = (regZ >> (counter - 1.U))(0)
  val shifted = Cat(regR(W - 2, 0), bitIn)
  val negStep = regR(W - 1) =/= regD(W - 1)
  val stepR   = Mux(negStep, shifted + regD, shifted - regD)(W - 1, 0)

  // Compensation (decode of the digit set {-1, 1}, correction of the remainder, special results).
  val negD   = (0.U(W.W) - regD)(W - 1, 0)
  val decQ   = ((regQ << 1) + 1.U)(W - 1, 0)
  val compQ  = WireDefault(decQ)
  val compR  = WireDefault(regR)
  when(regR =/= 0.U) {
    when(regR === regD) {
      compR := (regR - regD)(W - 1, 0)
      compQ := (decQ + 1.U)(W - 1, 0)
    }.elsewhen(regR === negD) {
      compR := (regR + regD)(W - 1, 0)
      compQ := (decQ - 1.U)(W - 1, 0)
    }.elsewhen(regR(W - 1) =/= regZ(W - 1)) {
      when(regR(W - 1) =/= regD(W - 1)) {
        compR := (regR + regD)(W - 1, 0)
        compQ := (decQ - 1.U)(W - 1, 0)
      }.otherwise {
        compR := (regR - regD)(W - 1, 0)
        compQ := (decQ + 1.U)(W - 1, 0)
      }
    }
  }
  when(regD === 0.U) { // divide by zero (RISC-V: quotient all ones, remainder the dividend)
    compQ := Fill(W, 1.U(1.W))
    compR := regZ
  }.elsewhen(regSigned && regZ(31, 0) === "h80000000".U && regD(31, 0) === "hffffffff".U && regZ(W - 1) && regD(W - 1)) {
    compQ := regZ // signed overflow: quotient = dividend, remainder 0
    compR := 0.U
  }

  when(io.req.fire && !acceptKilled) {
    rq        := rqIn
    regZ      := zIn
    regD      := dIn
    regQ      := 0.U
    regR      := Mux(zIn(W - 1), Fill(W, 1.U(1.W)), 0.U(W.W))
    regSigned := inSigned
    counter   := countSignificantBits(zIn)
    phase     := QdPhase.FirstBit
    busy      := true.B
  }.elsewhen(busy) {
    when(killRunning) {
      busy  := false.B
      phase := QdPhase.Finished
    }.otherwise {
      switch(phase) {
        is(QdPhase.FirstBit) {
          regR    := stepR
          regQ    := Mux(negStep, Fill(W, 1.U(1.W)), 0.U(W.W))
          counter := counter - 1.U
          phase   := Mux(counter === 1.U, QdPhase.Compensating, QdPhase.Processing)
        }
        is(QdPhase.Processing) {
          regR    := stepR
          regQ    := Mux(negStep, regQ << 1, (regQ << 1) | 1.U)(W - 1, 0)
          counter := counter - 1.U
          phase   := Mux(counter === 1.U, QdPhase.Compensating, QdPhase.Processing)
        }
        is(QdPhase.Compensating) {
          regQ  := compQ
          regR  := compR
          phase := QdPhase.Finished
        }
        is(QdPhase.Finished) {
          busy := false.B
        }
      }
    }
  }

  io.resp.valid       := busy && phase === QdPhase.Finished && !killRunning
  io.resp.bits.robTag := rq.robTag
  io.resp.bits.prd    := rq.prd
  io.resp.bits.hasRd  := rq.hasRd
  io.resp.bits.data   := Mux(rq.op(1), regR(31, 0), regQ(31, 0))
}
