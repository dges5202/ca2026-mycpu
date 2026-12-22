// SPDX-License-Identifier: MIT
package ooo.csr

/** Exception / interrupt codes (Privileged Table 3.6), mirrored from Lab T3 `mycpu.common.Trap`. */
object Trap {
  val InstMisaligned  = 0L
  val InstAccessFault = 1L
  val Illegal         = 2L
  val Breakpoint      = 3L
  val LoadMisaligned  = 4L
  val LoadAccessFault = 5L
  val StoreMisaligned = 6L
  val StoreAccess     = 7L
  val EcallM          = 11L

  val Msi = 3
  val Mti = 7
  val Mei = 11

  val interrupts: Seq[Int] = Seq(Msi, Mti, Mei)
  val pendingMask: Long    = interrupts.map(1L << _).sum

  val raisedExceptions: Long = Seq(
    InstMisaligned,
    InstAccessFault,
    Illegal,
    Breakpoint,
    LoadMisaligned,
    LoadAccessFault,
    StoreMisaligned,
    StoreAccess,
    EcallM
  ).map(1L << _).sum

  val legalExceptions: Long = 0x8bbffL
  val legalInterrupts: Long = 0xaaaL

  def legalCause(cause: Long): Boolean = {
    val code = cause & 0x7fffffffL
    code < 32 && ((if ((cause >> 31 & 1) != 0) legalInterrupts else legalExceptions) >> code & 1) != 0
  }
}

/** The programmable counters (D-116): `mhpmcounter3` to `mhpmcounter31`, with the events of [[CoreEvents]]. */
object Counters {
  val firstHpm        = 3
  val maxProgrammable = 29
  /** `mhpmevent3..31` are 8-bit fields (D-133, the spec). Only the low `selectBits` select an event, and only when the value is below the event count. */
  val eventBits       = 8
  val selectBits      = chisel3.util.log2Ceil(CoreEvents.count)
  require(CoreEvents.count <= (1 << selectBits) && selectBits <= eventBits)

  /** The bits of `mcountinhibit` that exist with `n` programmable counters: CY, IR and theirs (bit 1 is hardwired 0). */
  def inhibitMask(n: Int): Long = 5L | (((1L << n) - 1) << firstHpm)
}
