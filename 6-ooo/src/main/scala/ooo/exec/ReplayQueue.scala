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
  *     its data (`pendingMask`); everything behind it waits too.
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
    /** Physical registers whose load missed and has not returned data yet. */
    val pendingMask = Input(UInt(c.physRegs.W))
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
  val headUops = io.push.map { p =>
    val w = Wire(Valid(new LutRamWrite(1 << idxBits, p.bits.getWidth)))
    w.valid     := doPush
    w.bits.addr := tail
    w.bits.data := p.bits.asUInt
    val rd = LutRam(1 << idxBits, p.bits.getWidth, Seq(nextHead), w, clock).head
    RegNext(Mux(doPush && tail === nextHead, p.bits.asUInt, rd)).asTypeOf(new MicroOp)
  }

  def waits(u: MicroOp): Bool =
    (u.hasRs1 && u.prs1 =/= 0.U && io.pendingMask(u.prs1)) ||
      (u.hasRs2 && u.prs2 =/= 0.U && io.pendingMask(u.prs2))

  val headLive = uopV(head).asUInt.orR
  def isFenceI(u: MicroOp): Bool = u.isFence && u.inst(12)
  val headWait = (0 until lanes)
    .map(k => uopV(head)(k) && (waits(headUops(k)) || (isFenceI(headUops(k)) && io.fenceIWait)))
    .reduce(_ || _)
  val remove   = count =/= 0.U && (!headLive || (sinceOut >= interval(head) && !headWait))

  io.popFire := remove && headLive
  for (k <- 0 until lanes) {
    io.pop(k).valid := io.popFire && uopV(head)(k)
    io.pop(k).bits  := headUops(k)
  }
  io.almostFull := count >= (n - inflight).U
  io.hasDiv := (0 until n)
    .map(i => (0 until lanes).map(k => uopV(i)(k) && isDiv(i)(k)).reduce(_ || _))
    .reduce(_ || _)
  io.count := count

  for (i <- 0 until n; k <- 0 until lanes) {
    when(killed(tags(i)(k))) {
      uopV(i)(k) := false.B
    }
  }
  nextHead := Mux(remove, inc(head), head)
  when(remove) {
    uopV(head).foreach(_ := false.B)
  }
  head := nextHead

  when(doPush) {
    for (k <- 0 until lanes) {
      tags(tail)(k)  := io.push(k).bits.robTag
      isDiv(tail)(k) := io.push(k).bits.isDivOp
      uopV(tail)(k) := io.push(k).valid
    }
    interval(tail) := sinceIn
    tail           := inc(tail)
  }
  assert(!(doPush && count === n.U), "ReplayQueue overflow")

  sinceIn  := Mux(doPush, 0.U, satInc(sinceIn))
  sinceOut := Mux(remove, 0.U, satInc(sinceOut))
  count    := count + doPush.asUInt - remove.asUInt
}
