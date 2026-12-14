// SPDX-License-Identifier: MIT
package ooo.exec

/** Cycles from a producer's select to the earliest select of a dependent (D-019, ADR-0006).
  *
  * Without bypass a dependent may read the PRF (RR, two cycles after its select) only in the cycle
  * after the producer's WB: int WB is select + 4, mem and complex WB are select + 6.
  */
object WakeLatency {
  val Alu     = 3
  val Mem     = 5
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
  val n   = 8
}
