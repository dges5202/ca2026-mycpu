// SPDX-License-Identifier: MIT
package ooo.csr

import chisel3._

/** The events of the core (spec "Cycle accounting" and "Event counters"), by ID. Each adds 0 to 7 in a cycle.
  *
  * A cycle in which an instruction commits counts as `commitCycle` and in no partition event; every other cycle counts in
  * exactly one, the first in `partition` whose condition holds (D-111). So cycles - commitCycle = the sum of the partition.
  * It is a partition by priority, not a causal breakdown.
  */
object CoreEvents {
  val names: Seq[String] = Seq(
    "none",
    "commit_cycle",      // cycles with at least one commit
    "commit_below_width", // of those, the ones with fewer commits than the commit width
    // the partition, in the order of its priority
    "serial_trap",       // serialization or trap
    "front_empty",       // the ROB is empty: I$ miss, or refill after a mispredict
    "rob_full",
    "iq_full",
    "lsq_full",
    "head_dcache_miss",
    "head_device",       // always 0 here: a device load is serialized (D-092), which comes first
    "head_executing",
    "other",
    // replayed instructions, by why their operand was invalid
    "replay_load_miss",  // it comes from a load that missed the D$
    "replay_load_late",  // from a load that hits but got no data in its cycle (port taken, older load first)
    "replay_chain",      // from an instruction that is replayed itself, or that faults (then both are flushed)
    "replay_fencei",     // a fence.i that waits for the cache flush
    // mispredictions of committed instructions
    "misp_cond",         // direction of a conditional branch
    "misp_btb",          // target or kind from the BTB: corrected at decode, or an indirect jump at execute
    "misp_ras",          // a return that execute had to correct
    "icache_miss",
    "dcache_miss",       // loads and stores that get an MSHR
    "mshrs_busy",        // cycles with all MSHRs taken
    "order_violation",
    "load_forwarded"     // loads that get every byte from the store queue
  )
  val count: Int = names.size
  def id(name: String): Int = names.indexOf(name).ensuring(_ >= 0, name)
  val partition: Seq[String] = names.slice(id("serial_trap"), id("other") + 1)
  def vector: Vec[UInt] = Vec(count, UInt(3.W))
}

/** Chooses the partition event of a cycle without a commit. */
class CyclePartition extends RawModule {
  val io = IO(new Bundle {
    val state     = Input(new CycleState)
    val committed = Input(Bool())
    val events    = Output(Vec(CoreEvents.partition.size, Bool()))
  })
  private val s = io.state
  private val conditions = Seq(
    s.serial || s.trap, !s.headValid, s.robFull, s.iqFull, s.lqFull || s.sqFull, s.headMiss, s.headDev, s.headBusy, true.B)
  require(conditions.size == CoreEvents.partition.size)
  private var open = !io.committed
  for ((e, cond) <- io.events.zip(conditions)) {
    e    := open && cond
    open = open && !cond
  }
}
