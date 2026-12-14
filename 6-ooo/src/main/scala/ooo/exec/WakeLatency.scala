// SPDX-License-Identifier: MIT
package ooo.exec

/** Cycles from a producer's select to the earliest select of a dependent (D-019, ADR-0006).
  *
  * RSD `SchedulerTypes.sv`: ISSUE_QUEUE_INT_LATENCY = 1, _MEM_LATENCY = 3, _COMPLEX_LATENCY = 3 + 2.
  * A dependent reads its operands in RR, two cycles after its select. It then finds an int result in
  * EX (select + 3) and a load result in MA (select + 5). The complex pipe has no bypass (D-020), so
  * its dependents wait for the PRF write in WB (select + 6).
  */
object WakeLatency {
  val Alu     = 1
  val Mem     = 3
  val Complex = 5
}

/** Bit positions of `Core.io.flushHit`. */
object StageHit {
  val IS  = 0
  val RR  = 1
  val EX  = 2
  val WB  = 3
  val MT  = 4
  val MA  = 5
  val MWB = 6
  val REC = 7
  // Front end: fetch, predecode, decode, rename, dispatch
  val IF  = 8
  val PD  = 9
  val ID  = 10
  val RN  = 11
  val DS  = 12
  val n   = 13
}
