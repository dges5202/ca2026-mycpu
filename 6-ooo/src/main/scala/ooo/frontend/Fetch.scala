// SPDX-License-Identifier: MIT
package ooo.frontend

import chisel3._
import chisel3.util._
import ooo.common.{FetchedInst, LineMemPort, Redirect}
import ooo.config.CoreConfig

/** Line-based fetch: up to `fetchWidth` words from one I$ line (`fetchCrossLine=false`). */
class Fetch(implicit c: CoreConfig) extends Module {
  val wpl   = c.wordsPerLine
  val depth = 2
  require(c.fetchWidth <= wpl)

  val io = IO(new Bundle {
    val imem       = new LineMemPort(c.icacheLineBytes)
    val active     = Input(Bool())
    val redirect   = Input(new Redirect)
    val predTaken  = Input(Vec(c.fetchWidth, Bool()))
    val predTarget = Input(Vec(c.fetchWidth, UInt(32.W)))
    val deq        = Decoupled(Vec(c.fetchWidth, Valid(new FetchedInst)))
  })

  val countBits   = log2Ceil(depth + 1)
  val pc          = RegInit(c.resetPc.U(32.W))
  val outstanding = RegInit(0.U(countBits.W))
  val dropping    = RegInit(0.U(countBits.W))

  val lineMask = ~((c.icacheLineBytes - 1).U(32.W))
  val reqLine  = pc & lineMask

  val req  = io.imem.req
  val resp = io.imem.resp
  req.bits.addr := reqLine

  val flush    = io.redirect.valid
  val inFlight = outstanding + req.fire.asUInt - resp.valid.asUInt
  val keep     = resp.valid && !flush && dropping === 0.U

  val bufValid = RegInit(false.B)
  val bufData  = Reg(UInt((c.icacheLineBytes * 8).W))
  val bufFault = RegInit(false.B)
  val bufPc    = RegInit(c.resetPc.U(32.W))

  req.valid := io.active && outstanding < depth.U && (!bufValid || io.deq.fire)

  when(flush) {
    bufValid    := false.B
    pc          := io.redirect.target
    outstanding := inFlight
    dropping    := inFlight
  }.otherwise {
    when(keep) {
      bufValid := true.B
      bufData  := resp.bits.data
      bufFault := resp.bits.fault
      bufPc    := pc
    }.elsewhen(io.deq.fire) {
      bufValid := false.B
    }

    when(resp.valid && dropping =/= 0.U) {
      dropping := dropping - 1.U
    }
    when(req.fire || resp.valid) {
      outstanding := inFlight
    }
  }

  val startOff = bufPc(c.lineOffsetBits - 1, 2)
  val words    = Wire(Vec(wpl, UInt(32.W)))
  for (i <- 0 until wpl) {
    words(i) := bufData(32 * (i + 1) - 1, 32 * i)
  }

  val group = Wire(Vec(c.fetchWidth, Valid(new FetchedInst)))
  for (i <- 0 until c.fetchWidth) {
    val wordIdx = startOff + i.U
    val ok      = bufValid && wordIdx < wpl.U
    val lineBase = bufPc & lineMask
    group(i).valid      := ok
    group(i).bits.pc    := lineBase + (wordIdx << 2)
    group(i).bits.inst  := Mux(ok, words(wordIdx), 0.U)
    group(i).bits.fault := bufFault
  }

  val kill = Wire(Vec(c.fetchWidth, Bool()))
  kill(0) := false.B
  for (i <- 1 until c.fetchWidth) {
    kill(i) := kill(i - 1) || (group(i - 1).valid && io.predTaken(i - 1))
  }

  val outGroup = Wire(Vec(c.fetchWidth, Valid(new FetchedInst)))
  for (i <- 0 until c.fetchWidth) {
    outGroup(i).valid := group(i).valid && !kill(i)
    outGroup(i).bits  := group(i).bits
  }

  io.deq.valid := bufValid
  io.deq.bits  := outGroup

  when(!flush && io.deq.fire) {
    val takenOh = VecInit((0 until c.fetchWidth).map(i => outGroup(i).valid && io.predTaken(i)))
    when(takenOh.asUInt.orR) {
      pc := Mux1H(takenOh, io.predTarget)
    }.otherwise {
      val lastPc = MuxCase(
        bufPc,
        (0 until c.fetchWidth).reverse.map(i => (outGroup(i).valid, outGroup(i).bits.pc))
      )
      pc := lastPc + 4.U
    }
  }.elsewhen(!flush && keep && !bufValid) {
    // First time we latch this line, leave `pc` until deq advances it.
  }
}
