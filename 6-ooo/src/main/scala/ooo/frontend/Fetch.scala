// SPDX-License-Identifier: MIT
package ooo.frontend

import chisel3._
import chisel3.util._
import ooo.common.{FetchedInst, LineMemPort, Redirect}
import ooo.config.CoreConfig

/** Line-based fetch: up to `fetchWidth` consecutive words, from one I$ line (RSD) or from up to `fetchMaxLines`.
  *
  * The next-PC selection and the I$ request are RSD's NextPC stage; the line buffer is its Fetch stage.
  * A redirect selects the request address in its own cycle, so the target is in the buffer one cycle later.
  */
class Fetch(implicit c: CoreConfig) extends Module {
  val wpl   = c.wordsPerLine
  val depth = 2
  val lines = c.fetchMaxLines
  require(c.fetchWidth <= wpl * lines)

  val io = IO(new Bundle {
    val imem       = new LineMemPort(c.icacheLineBytes, c.fetchMaxLines, c.icacheWays)
    val active     = Input(Bool())
    val redirect   = Input(new Redirect)
    /** With `redirect`: the first instruction at the target goes alone and is renamed serialized (D-092). */
    val serialNext = Input(Bool())
    val predTaken  = Input(Vec(c.fetchWidth, Bool()))
    val predTarget = Input(Vec(c.fetchWidth, UInt(32.W)))
    /** `predTaken` with the slot taken as valid: for the next fetch address, which is used only when the group leaves. */
    val predTakenRaw = Input(Vec(c.fetchWidth, Bool()))
    val deq        = Decoupled(Vec(c.fetchWidth, Valid(new FetchedInst)))
    /** Slots in the fetched line or lines before the prediction and serialization kills (RSD's IF lanes). */
    val lineValid  = Output(Vec(c.fetchWidth, Bool()))
    /** PC of the group that leaves the line buffer next (RSD `NextPCStageIF.pcOut`). */
    val nextPc     = Output(UInt(32.W))
    /** The line buffer holds a line, or a request is still in flight (from registers, for the interrupt check, D-150). */
    val held       = Output(Bool())
    /** The PC of each slot in the next cycle when a new line comes (`keep`), if the group leaves (`deq.fire`) and if it
      * does not; without a new line the slot PCs stay (`slotPc`). The predictor reads its block RAM tables a cycle early
      * for each case. */
    val nextSlotPcFire = Output(Vec(c.fetchWidth, UInt(32.W)))
    val nextSlotPcHold = Output(Vec(c.fetchWidth, UInt(32.W)))
    val slotPc         = Output(Vec(c.fetchWidth, UInt(32.W)))
    val keep           = Output(Bool())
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
  req.bits.addr := (if (lines == 1) reqLine else fetchPc) // with the word offset, to see which lines it needs

  val flush       = io.redirect.valid
  // A decode redirect for a misaligned jump or a wrong-path word can have bit 1 set; fetch addresses words (D-145).
  val redirTarget = Cat(io.redirect.target(31, 2), 0.U(2.W))
  val inFlight    = outstanding + req.fire.asUInt - resp.valid.asUInt
  // Responses come back in order, so one that arrives while older requests are outstanding is theirs.
  // On a redirect those are all wrong path; only the request made in this cycle is kept.
  val respOld = resp.valid && outstanding =/= 0.U
  val keep    = resp.valid && dropping === 0.U && !(flush && respOld)

  val bufValidR = RegInit(false.B)
  // The lines come in the cycle after the answer. They are kept from then on, for as long as the group cannot leave.
  val bufNew   = RegNext(keep, false.B)
  // An I$ miss is found in that cycle (D-120): then the buffer stays empty and the line is asked for again.
  val bufMiss  = bufNew && !io.imem.hit
  val bufValid = bufValidR && !bufMiss
  def held[T <: Data](line: T): T = Mux(bufNew, line, RegEnable(line, bufNew))
  val bufData  = held(resp.bits.data)
  val bufFault = RegInit(false.B)
  val bufMore  = io.imem.more.map(held(_))
  val bufMoreD = io.imem.moreData.map(held(_))
  val bufSer   = (Seq(held(resp.bits.serial)) ++ io.imem.moreSerial.map(held(_))).flatMap(s => (0 until wpl).map(i => s(i)))
  val bufPc    = RegInit(c.resetPc.U(32.W))
  // With more than one line, the PC of each slot is set with the line: the predictor's lookups start from registers,
  // not from an adder. With one line the slot PC is the line base and the word offset, with no carry.
  val bufSlotPc = RegInit(VecInit((0 until c.fetchWidth).map(i => (c.resetPc + 4 * i).U(32.W))))
  val serFirst = RegInit(false.B) // the next group out starts at a target to serialize (D-092)

  req.valid := io.active && outstanding < depth.U && (!bufValid || io.deq.fire || flush)

  when(keep) {
    bufValidR := true.B
    bufFault  := resp.bits.fault
    bufPc     := fetchPc
    for (i <- 0 until c.fetchWidth) bufSlotPc(i) := fetchPc + (4 * i).U
  }.elsewhen(io.deq.fire || flush || bufMiss) {
    bufValidR := false.B
  }
  when(flush) {
    pc       := redirTarget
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

  // the slot PCs from the buffer PC, or with more than one line from the slot PC registers
  def slotPcs(bp: UInt, slot: Seq[UInt]): Seq[UInt] = (0 until c.fetchWidth).map { i =>
    if (lines > 1) slot(i) else (bp & lineMask) + ((bp(c.lineOffsetBits - 1, 2) +& i.U) << 2)
  }
  def nextSlotPcs(fp: UInt): Vec[UInt] = VecInit(slotPcs(fp, (0 until c.fetchWidth).map(i => fp + (4 * i).U)))
  io.slotPc := VecInit(slotPcs(bufPc, bufSlotPc))
  io.keep   := keep

  val startOff = bufPc(c.lineOffsetBits - 1, 2)
  val lineWords = Seq(bufData) ++ bufMoreD
  val words     = VecInit(lineWords.flatMap(l => (0 until wpl).map(i => l(32 * (i + 1) - 1, 32 * i))))
  val nWords    = (1 until lines).map(k => Mux(bufMore(k - 1), wpl.U, 0.U)).foldLeft(wpl.U)(_ +& _)

  val group = Wire(Vec(c.fetchWidth, Valid(new FetchedInst)))
  for (i <- 0 until c.fetchWidth) {
    val wordIdx = startOff +& i.U
    val ok      = bufValid && wordIdx < nWords
    val lineBase = bufPc & lineMask
    group(i).valid      := ok
    group(i).bits.pc    := slotPcs(bufPc, bufSlotPc)(i)
    if (lines > 1) assert(!bufValid || bufSlotPc(i) === lineBase + (wordIdx << 2), "slot PC register")
    group(i).bits.inst  := Mux(ok, words(wordIdx(log2Ceil(wpl * lines) - 1, 0)), 0.U)
    group(i).bits.fault := bufFault
    group(i).bits.serial := (i == 0).B && serFirst
  }

  // A serialized op (SYSTEM or MISC-MEM opcode: CSR, ecall, ebreak, mret, wfi, fence, fence.i) leaves in a
  // group of its own, so that rename sees it alone in slot 0 (D-090; RSD's decode sends it alone).
  // from the bits the I$ found for each word, not from the chosen word (`serOpA`: the slot taken as valid, see `outA`)
  val serOpA = VecInit(group.zipWithIndex.map { case (g, i) =>
    val wordIdx = startOff +& i.U
    wordIdx < nWords && VecInit(bufSer)(wordIdx(log2Ceil(wpl * lines) - 1, 0)) || g.bits.serial
  })
  val serOp = VecInit(group.zipWithIndex.map { case (g, i) =>
    val s = g.valid && serOpA(i) || g.bits.serial
    assert(s === (Fetch.serialized(g.bits.inst) || g.bits.serial), "serialized bits of the line")
    s
  })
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
  io.held      := bufValidR || outstanding =/= 0.U
  io.lineValid := VecInit(group.map(_.valid))
  io.deq.valid := bufValid
  io.deq.bits  := outGroup

  // The next address is used only when the group leaves, so its slots are taken from the buffer as if the line hit:
  // the I$ hit found in this cycle is not on the way from the line to the next request.
  val validA0 = (0 until c.fetchWidth).map(i => bufValidR && (startOff +& i.U) < nWords)
  // D-153: each slot's valid and serial bits for each case of the lines' ways (or none), from every way's serial bits;
  // the I$ hits choose them, so the hits are not before the word choice on the way to the next address.
  def slotBits(ser: Seq[UInt], more: Seq[Bool]): Seq[(Bool, Bool)] = {
    val n  = (1 until lines).map(k => Mux(more(k - 1), wpl.U, 0.U)).foldLeft(wpl.U)(_ +& _)
    val sb = ser.flatMap(s => (0 until wpl).map(i => s(i)))
    (0 until c.fetchWidth).map { i =>
      val wordIdx = startOff +& i.U
      (bufValidR && wordIdx < n, wordIdx < n && VecInit(sb)(wordIdx(log2Ceil(wpl * lines) - 1, 0)) || group(i).bits.serial)
    }
  }
  def wayCases(k: Int): Seq[(Bool, UInt)] = {
    val o = io.imem.opts(k)
    o.map(w => (w.valid, w.bits)) :+ ((!o.map(_.valid).reduce(_ || _)), 0.U(wpl.W))
  }
  val cases = (0 until lines).foldLeft(Seq((true.B, Seq.empty[UInt], Seq.empty[Bool]))) { case (acc, k) =>
    for ((s, ser, more) <- acc; ((v, b), j) <- wayCases(k).zipWithIndex)
      yield (s && v, ser :+ b, if (k == 0) more else more :+ (j < io.imem.opts(k).length).B)
  }
  assert(!bufNew || PopCount(cases.map(_._1)) === 1.U, "one case of the I$ ways")
  val serR   = RegEnable(VecInit(bufSer.grouped(wpl).map(g => VecInit(g).asUInt).toSeq), bufNew)
  val moreR  = if (lines > 1) RegEnable(VecInit(bufMore), bufNew).toSeq else Seq.empty[Bool]
  val caseSl = cases.map { case (_, s, m) => slotBits(s, m) }
  val heldSl = slotBits(serR, moreR)
  val slots  = (0 until c.fetchWidth).map { i =>
    (Mux(bufNew, Mux1H(cases.map(_._1), caseSl.map(_(i)._1)), heldSl(i)._1),
      Mux(bufNew, Mux1H(cases.map(_._1), caseSl.map(_(i)._2)), heldSl(i)._2))
  }
  // D-154: only where c.fetchWayCases; elsewhere the slots come from the chosen line, as before D-153.
  val validA = if (c.fetchWayCases) slots.map(_._1) else validA0
  val serOpB = if (c.fetchWayCases) slots.map(_._2) else serOpA
  for (i <- 0 until c.fetchWidth)
    assert(!bufValidR || (validA(i) === validA0(i) && serOpB(i) === serOpA(i)), "fetch slots of the I$ way cases")
  val outA   = Wire(Vec(c.fetchWidth, Bool()))
  var killA: Bool = false.B
  for (i <- 0 until c.fetchWidth) {
    if (i > 0) killA = killA || (validA(i - 1) && (io.predTakenRaw(i - 1) || serOpB(i - 1))) || serOpB(i)
    outA(i) := validA(i) && !killA
    assert(!bufValid || (outA(i) === outGroup(i).valid && (outA(i) && io.predTakenRaw(i)) === (outGroup(i).valid && io.predTaken(i))),
      "fetch slots for the next address")
  }
  val takenOh = VecInit((0 until c.fetchWidth).map(i => outA(i) && io.predTakenRaw(i)))
  // The address after each slot is added from the registers, before the slots are known.
  val afterLast = MuxCase(
    bufPc + 4.U,
    (0 until c.fetchWidth).reverse.map(i => (outA(i), group(i).bits.pc + 4.U))
  )
  val deqNextPc = Mux(takenOh.asUInt.orR, Mux1H(takenOh, io.predTarget), afterLast)
  fetchPc := Mux(flush, redirTarget, Mux(io.deq.fire, deqNextPc, pc))
  io.imem.early(0).valid := flush
  io.imem.early(0).bits  := (if (lines == 1) redirTarget & lineMask else redirTarget)
  io.imem.early(1).valid := !flush && io.deq.fire
  io.imem.early(1).bits  := (if (lines == 1) deqNextPc & lineMask else deqNextPc)
  io.imem.early(2).valid := !flush && !io.deq.fire
  io.imem.early(2).bits  := (if (lines == 1) pc & lineMask else pc)
  io.nextSlotPcFire := nextSlotPcs(Mux(flush, redirTarget, deqNextPc))
  io.nextSlotPcHold := nextSlotPcs(Mux(flush, redirTarget, pc))

  when(!flush && io.deq.fire) {
    pc := deqNextPc
  }
}

object Fetch {

  /** The instruction goes through rename alone, once the ROB is empty (D-090): SYSTEM or MISC-MEM opcode. */
  def serialized(inst: UInt): Bool = inst(6, 0) === "b1110011".U || inst(6, 0) === "b0001111".U

  /** `serialized` for each word of a line (bit i: word i). */
  def serialBits(line: UInt, words: Int): UInt = VecInit((0 until words).map(i => serialized(line(32 * i + 31, 32 * i)))).asUInt
}
