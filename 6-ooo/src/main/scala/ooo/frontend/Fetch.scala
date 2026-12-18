// SPDX-License-Identifier: MIT
package ooo.frontend

import chisel3._
import chisel3.util._
import ooo.common.{FetchedInst, LineMemPort, Redirect}
import ooo.config.CoreConfig

/** Line-based fetch: up to `fetchWidth` words from one I$ line (`fetchCrossLine=false`).
  *
  * The next-PC selection and the I$ request are RSD's NextPC stage; the line buffer is its Fetch stage.
  * A redirect selects the request address in its own cycle, so the target is in the buffer one cycle later.
  */
class Fetch(implicit c: CoreConfig) extends Module {
  val wpl   = c.wordsPerLine
  val depth = 2
  require(c.fetchWidth <= wpl)

  val io = IO(new Bundle {
    val imem       = new LineMemPort(c.icacheLineBytes)
    val active     = Input(Bool())
    val redirect   = Input(new Redirect)
    /** With `redirect`: the first instruction at the target goes alone and is renamed serialized (D-092). */
    val serialNext = Input(Bool())
    val predTaken  = Input(Vec(c.fetchWidth, Bool()))
    val predTarget = Input(Vec(c.fetchWidth, UInt(32.W)))
    val deq        = Decoupled(Vec(c.fetchWidth, Valid(new FetchedInst)))
    /** Slots in the line before the prediction and serialization kills (RSD's IF lanes). */
    val lineValid  = Output(Vec(c.fetchWidth, Bool()))
    /** PC of the group that leaves the line buffer next (RSD `NextPCStageIF.pcOut`). */
    val nextPc     = Output(UInt(32.W))
  })

  val countBits   = log2Ceil(depth + 1)
  val pc          = RegInit(c.resetPc.U(32.W))
  val outstanding = RegInit(0.U(countBits.W))
  val dropping    = RegInit(0.U(countBits.W))

  val lineMask = ~((c.icacheLineBytes - 1).U(32.W))
  val fetchPc  = Wire(UInt(32.W))
  val reqLine  = fetchPc & lineMask

  val req  = io.imem.req
  val resp = io.imem.resp
  req.bits.addr := reqLine

  val flush    = io.redirect.valid
  val inFlight = outstanding + req.fire.asUInt - resp.valid.asUInt
  // Responses come back in order, so one that arrives while older requests are outstanding is theirs.
  // On a redirect those are all wrong path; only the request made in this cycle is kept.
  val respOld = resp.valid && outstanding =/= 0.U
  val keep    = resp.valid && dropping === 0.U && !(flush && respOld)

  val bufValid = RegInit(false.B)
  val bufData  = Reg(UInt((c.icacheLineBytes * 8).W))
  val bufFault = RegInit(false.B)
  val bufPc    = RegInit(c.resetPc.U(32.W))
  val serFirst = RegInit(false.B) // the next group out starts at a target to serialize (D-092)

  req.valid := io.active && outstanding < depth.U && (!bufValid || io.deq.fire || flush)

  when(keep) {
    bufValid := true.B
    bufData  := resp.bits.data
    bufFault := resp.bits.fault
    bufPc    := fetchPc
  }.elsewhen(io.deq.fire || flush) {
    bufValid := false.B
  }
  when(flush) {
    pc       := io.redirect.target
    dropping := outstanding - respOld.asUInt
  }.elsewhen(resp.valid && dropping =/= 0.U) {
    dropping := dropping - 1.U
  }
  outstanding := inFlight
  when(flush) {
    serFirst := io.serialNext
  }.elsewhen(io.deq.fire) {
    serFirst := false.B
  }

  val startOff = bufPc(c.lineOffsetBits - 1, 2)
  val words    = Wire(Vec(wpl, UInt(32.W)))
  for (i <- 0 until wpl) {
    words(i) := bufData(32 * (i + 1) - 1, 32 * i)
  }

  val group = Wire(Vec(c.fetchWidth, Valid(new FetchedInst)))
  for (i <- 0 until c.fetchWidth) {
    val wordIdx = startOff +& i.U
    val ok      = bufValid && wordIdx < wpl.U
    val lineBase = bufPc & lineMask
    group(i).valid      := ok
    group(i).bits.pc    := lineBase + (wordIdx << 2)
    group(i).bits.inst  := Mux(ok, words(wordIdx(c.lineOffsetBits - 3, 0)), 0.U)
    group(i).bits.fault := bufFault
    group(i).bits.serial := (i == 0).B && serFirst
  }

  // A serialized op (SYSTEM or MISC-MEM opcode: CSR, ecall, ebreak, mret, wfi, fence, fence.i) leaves in a
  // group of its own, so that rename sees it alone in slot 0 (D-090; RSD's decode sends it alone).
  val serOp = VecInit(group.map(g => Fetch.serialized(g.bits.inst) || g.bits.serial))
  val kill  = Wire(Vec(c.fetchWidth, Bool()))
  kill(0) := false.B
  for (i <- 1 until c.fetchWidth) {
    kill(i) := kill(i - 1) || (group(i - 1).valid && (io.predTaken(i - 1) || serOp(i - 1))) || serOp(i)
  }

  val outGroup = Wire(Vec(c.fetchWidth, Valid(new FetchedInst)))
  for (i <- 0 until c.fetchWidth) {
    outGroup(i).valid := group(i).valid && !kill(i)
    outGroup(i).bits  := group(i).bits
  }

  io.nextPc    := pc
  io.lineValid := VecInit(group.map(_.valid))
  io.deq.valid := bufValid
  io.deq.bits  := outGroup

  val takenOh = VecInit((0 until c.fetchWidth).map(i => outGroup(i).valid && io.predTaken(i)))
  val lastPc  = MuxCase(
    bufPc,
    (0 until c.fetchWidth).reverse.map(i => (outGroup(i).valid, outGroup(i).bits.pc))
  )
  val deqNextPc = Mux(takenOh.asUInt.orR, Mux1H(takenOh, io.predTarget), lastPc + 4.U)
  fetchPc := Mux(flush, io.redirect.target, Mux(io.deq.fire, deqNextPc, pc))

  when(!flush && io.deq.fire) {
    pc := deqNextPc
  }
}

object Fetch {

  /** The instruction goes through rename alone, once the ROB is empty (D-090): SYSTEM or MISC-MEM opcode. */
  def serialized(inst: UInt): Bool = inst(6, 0) === "b1110011".U || inst(6, 0) === "b0001111".U
}
