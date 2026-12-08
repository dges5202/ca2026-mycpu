// SPDX-License-Identifier: MIT
package ooo.csr

import chisel3._

/** HPM event IDs (D12 defaults). Adapted from Lab `HpmEvents` without StudentConfig. */
object HpmEvents {
  val NoEvent = 0

  // D12 order: 1..8
  val DividerBusy     = 1
  val TakenBranch     = 2
  val TrapTaken       = 3
  val LoadUseStall    = 4
  val FlushBubble     = 5
  val InstructionWait = 6
  val DataWait        = 7
  val Other           = 8

  val count = 8
  val partition: Seq[Int] =
    Seq(DataWait, InstructionWait, DividerBusy, LoadUseStall, FlushBubble, Other)
  val occurrences: Seq[Int] = Seq(TakenBranch, TrapTaken)

  def vector: Vec[Bool] = Vec(count, Bool())

  def pulse(events: Vec[Bool], id: Int): Bool = {
    require(id >= 1 && id <= count)
    events(id - 1)
  }
}

class CycleStatus extends Bundle {
  val retired          = Bool()
  val data_wait        = Bool()
  val instruction_wait = Bool()
  val divider_busy     = Bool()
  val load_use_stall   = Bool()
  val flush_bubble     = Bool()
  val taken_branch     = Bool()
  val trap_taken       = Bool()
}

class HpmClassifier extends RawModule {
  val io = IO(new Bundle {
    val status = Input(new CycleStatus)
    val events = Output(HpmEvents.vector)
  })

  private val s = io.status
  private val reasons = Seq(
    HpmEvents.DataWait        -> s.data_wait,
    HpmEvents.InstructionWait -> s.instruction_wait,
    HpmEvents.DividerBusy     -> s.divider_busy,
    HpmEvents.LoadUseStall    -> s.load_use_stall,
    HpmEvents.FlushBubble     -> s.flush_bubble,
    HpmEvents.Other           -> true.B
  )
  require(reasons.map(_._1) == HpmEvents.partition)

  private val retired = s.retired && !s.trap_taken
  private var open    = !retired
  for ((id, reason) <- reasons) {
    HpmEvents.pulse(io.events, id) := open && reason
    open = open && !reason
  }
  HpmEvents.pulse(io.events, HpmEvents.TakenBranch) := s.taken_branch && retired
  HpmEvents.pulse(io.events, HpmEvents.TrapTaken)   := s.trap_taken
}
