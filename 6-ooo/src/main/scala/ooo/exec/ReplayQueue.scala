// SPDX-License-Identifier: MIT
package ooo.exec

import chisel3._
import chisel3.util._
import ooo.common.{AgeTag, LutRam, LutRamWrite, MicroOp}
import ooo.config.CoreConfig

/** Replay queue, after RSD `Scheduler/ReplayQueue.sv` (ADR-0006).
  *
  * One entry is the group of uops that reached the record stage with an invalid operand in the same
  * cycle. Groups leave in order and go straight back to the IS stage (they do not return to the issue
  * queue, which may be full of their own dependents). Two rules from RSD:
  *   - the spacing between groups is kept (`interval`, saturating at `maxInterval`), so a replayed
  *     consumer stays at least its producer's latency behind it;
  *   - the head waits while one of its sources is the destination of a load that is still waiting for
  *     its data (the pending mask); everything behind it waits too.
  * Flushed uops are dropped in place; a group with none left is removed without using an issue slot.
  * A uop is replayed on the lane it was recorded from, so its class still fits.
  *
  * @param inflight groups that can still arrive once `almostFull` is raised (IS, RR, EX, record)
  */
class ReplayQueue(val lanes: Int, val inflight: Int = 4, val maxInterval: Int = 5)(implicit c: CoreConfig) extends Module {
  private val n       = c.replayEntries
  require(n > inflight + 1)
  private val idxBits = log2Ceil(n)
  private val ivBits  = log2Ceil(maxInterval + 1)

  val io = IO(new Bundle {
    val push        = Input(Vec(lanes, Valid(new MicroOp)))
    val flush       = Input(Valid(UInt(c.robTagBits.W)))
    /** Physical registers whose load missed and has not returned data yet, as they will be in the next
      * cycle, without `pendSet` and `pendClr`: the wait of the head is looked up a cycle ahead, so it
      * comes from a register. */
    val pendingNext = Input(UInt(c.physRegs.W))
    /** A register becomes pending in the next cycle (it wins over `pendClr`). */
    val pendSet = Input(Valid(UInt(c.prfIdxBits.W)))
    /** A load returns its data: its register is not pending in the next cycle. */
    val pendClr = Input(Valid(UInt(c.prfIdxBits.W)))
    /** The caches are not flushed yet: a `fence.i` at the head waits (RSD `cacheFlushComplete`). */
    val fenceIWait  = Input(Bool())
    val pop         = Output(Vec(lanes, Valid(new MicroOp)))
    /** A group is issued this cycle: the IQ must not issue. Register-driven. */
    val popFire     = Output(Bool())
    /** The IQ must not issue: the groups in flight could fill the queue. Register-driven. */
    val almostFull  = Output(Bool())
    val hasDiv      = Output(Bool())
    val count       = Output(UInt(log2Ceil(n + 1).W))
  })

  def killed(tag: UInt): Bool =
    io.flush.valid && AgeTag.isOlder(io.flush.bits, tag, c.robTagBits)

  def inc(a: UInt): UInt    = Mux(a === (n - 1).U, 0.U, a + 1.U)
  def satInc(a: UInt): UInt = Mux(a === maxInterval.U, a, a + 1.U)

  // Only the head group is read, so the uops are in LUT RAM; every entry is looked at only for these two fields.
  val tags     = Reg(Vec(n, Vec(lanes, UInt(c.robTagBits.W))))
  val isDiv    = Reg(Vec(n, Vec(lanes, Bool())))
  val uopV     = RegInit(VecInit(Seq.fill(n)(VecInit(Seq.fill(lanes)(false.B)))))
  val interval = Reg(Vec(n, UInt(ivBits.W)))
  val head     = RegInit(0.U(idxBits.W))
  val tail     = RegInit(0.U(idxBits.W))
  val count    = RegInit(0.U(log2Ceil(n + 1).W))
  val sinceIn  = RegInit(maxInterval.U(ivBits.W)) // cycles since the last push
  val sinceOut = RegInit(maxInterval.U(ivBits.W)) // cycles since the last pop

  val doPush = io.push.map(_.valid).reduce(_ || _)
  // The head group is read from the RAM a cycle ahead, at the head of the next cycle, into registers, so the checks on it
  // start from registers. A group pushed into that entry in this cycle is taken from the push.
  val nextHead = Wire(UInt(idxBits.W))
  // A source of the head is the destination of a load still waiting for its data. The mask is looked
  // up a cycle ahead and kept; the set and the clear of that cycle come late, so they are kept as
  // register numbers and compared with the source when it is needed.
  val setR = RegNext(io.pendSet)
  val clrR = RegNext(io.pendClr)
  def srcs(u: MicroOp): Seq[(Bool, UInt)] = Seq((u.hasRs1 && u.prs1 =/= 0.U, u.prs1), (u.hasRs2 && u.prs2 =/= 0.U, u.prs2))
  // The register numbers of the set and the clear come early, so each lane's sources are compared with
  // them a cycle ahead too: only their valid bits are left for the cycle of use.
  val (headUops, headSrcPend, headPre) = io.push.map { p =>
    val w = Wire(Valid(new LutRamWrite(1 << idxBits, p.bits.getWidth)))
    w.valid     := doPush
    w.bits.addr := tail
    w.bits.data := p.bits.asUInt
    val rd = LutRam(1 << idxBits, p.bits.getWidth, Seq(nextHead), w, clock).head
    val next = Mux(doPush && tail === nextHead, p.bits.asUInt, rd).asTypeOf(new MicroOp)
    val s = srcs(next)
    // the compares are made for the pushed group and for the RAM's entry, and only their results are chosen: whether the
    // push goes in comes late
    def pre(u: MicroOp): Seq[Bool] = {
      val su = srcs(u)
      Seq(su.map { case (need, r) => need && io.pendSet.bits === r }.reduce(_ || _),
        su.map { case (need, r) => need && io.pendingNext(r) && io.pendClr.bits =/= r }.reduce(_ || _),
        su.map { case (need, r) => need && io.pendingNext(r) }.reduce(_ || _))
    }
    val fromPush = doPush && tail === nextHead
    val Seq(onSet, pendNoClr, pendAny) = pre(p.bits).zip(pre(rd.asTypeOf(new MicroOp))).map { case (a, b) => Mux(fromPush, a, b) }
    (RegNext(next), s.map { case (_, r) => RegNext(io.pendingNext(r)) }, (RegNext(onSet), RegNext(pendNoClr), RegNext(pendAny)))
  }.unzip3
  def headSrcWait(k: Int): Bool = srcs(headUops(k)).zip(headSrcPend(k)).map { case ((need, r), pend) =>
    need && (setR.valid && setR.bits === r || pend && !(clrR.valid && clrR.bits === r))
  }.reduce(_ || _)
  def headSrcWaitPre(k: Int): Bool = {
    val (onSet, pendNoClr, pendAny) = headPre(k)
    setR.valid && onSet || Mux(clrR.valid, pendNoClr, pendAny)
  }

  // The valid bits and the spacing of the head group are kept in registers too, written with the next
  // value of the entry that is the head in the next cycle, so `remove` starts from registers.
  val uopVNext = Wire(Vec(n, Vec(lanes, Bool())))
  val headV    = RegInit(VecInit(Seq.fill(lanes)(false.B)))
  val headIv   = Reg(UInt(ivBits.W))
  val headLive = headV.asUInt.orR
  def isFenceI(u: MicroOp): Bool = u.isFence && u.inst(12)
  val headWait = (0 until lanes)
    .map(k => headV(k) && (headSrcWaitPre(k) || (isFenceI(headUops(k)) && io.fenceIWait)))
    .reduce(_ || _)
  for (k <- 0 until lanes) assert(!headV(k) || headSrcWaitPre(k) === headSrcWait(k), "replay wait compared ahead")
  val remove   = count =/= 0.U && (!headLive || (sinceOut >= headIv && !headWait))

  io.popFire := remove && headLive
  for (k <- 0 until lanes) {
    io.pop(k).valid := io.popFire && headV(k)
    io.pop(k).bits  := headUops(k)
  }
  io.almostFull := count >= (n - inflight).U
  io.hasDiv := (0 until n)
    .map(i => (0 until lanes).map(k => uopV(i)(k) && isDiv(i)(k)).reduce(_ || _))
    .reduce(_ || _)
  io.count := count

  for (i <- 0 until n; k <- 0 until lanes) {
    val pushed = doPush && tail === i.U
    uopVNext(i)(k) := Mux(pushed, io.push(k).valid, !(remove && head === i.U) && !killed(tags(i)(k)) && uopV(i)(k))
    uopV(i)(k)     := uopVNext(i)(k)
  }
  nextHead := Mux(remove, inc(head), head)
  head     := nextHead
  headV    := uopVNext(nextHead)
  headIv   := Mux(doPush && tail === nextHead, sinceIn, interval(nextHead))
  assert(headV.asUInt === uopV(head).asUInt && (count === 0.U || headIv === interval(head)), "ReplayQueue head copy")

  when(doPush) {
    for (k <- 0 until lanes) {
      tags(tail)(k)  := io.push(k).bits.robTag
      isDiv(tail)(k) := io.push(k).bits.isDivOp
    }
    interval(tail) := sinceIn
    tail           := inc(tail)
  }
  assert(!(doPush && count === n.U), "ReplayQueue overflow")

  sinceIn  := Mux(doPush, 0.U, satInc(sinceIn))
  sinceOut := Mux(remove, 0.U, satInc(sinceOut))
  count    := count + doPush.asUInt - remove.asUInt
}
