// SPDX-License-Identifier: MIT
package ooo.csr

import chisel3._

/** What the core is doing in one cycle, for the cycle accounting. Raw conditions: several may hold at once, and no
  * priority is applied here (`scripts/cycle-partition.py` does that). The first field is the top bit of `asUInt`;
  * `sim/bench_main.cpp` counts the values, and the script has the same list of fields.
  */
class CycleState extends Bundle {
  val renamed  = UInt(2.W) // instructions that leave RN
  val headKind = UInt(2.W) // instruction at the ROB head: 0 other, 1 load, 2 divide, 3 multiply
  val headValid = Bool()   // the ROB is not empty
  val headBusy  = Bool()   // its head has not completed
  val headMiss  = Bool()   // the head is a load that missed the D$ and has no data yet
  val headDev   = Bool()   // the head is a device load without its data
  val serial    = Bool()   // a serialized instruction is at the head, or RN waits for one
  val trap      = Bool()   // trap, mret, device-load refetch or fence.i redirect in this cycle
  val robFull   = Bool()   // less room than one rename group, also below
  val iqFull    = Bool()
  val lqFull    = Bool()
  val sqFull    = Bool()
  val noReg     = Bool()   // the group in RN needs more physical registers than are free
  val iqReturn  = Bool()   // flushed IQ entries return to the free list: RN waits (D-088)
  val walk      = Bool()   // the ROB walk undoes renames: RN waits
  val rnHas     = Bool()   // RN holds a group
  val refill    = Bool()   // since the last back-end flush nothing has been renamed
  val icMiss    = Bool()   // the I$ handles a miss
  val intLeft   = Bool()   // an int instruction in the IQ is ready and not selected
  val intIdle   = Bool()   // an int lane selects nothing
  val loadLeft  = Bool()   // a load in the IQ is ready and not selected
  val retireMore = Bool()  // every commit slot is used and the next instruction could commit too
}
