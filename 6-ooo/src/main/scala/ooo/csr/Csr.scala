// SPDX-License-Identifier: MIT
package ooo.csr

/** CSR addresses (Privileged Tables 2.2–2.6), from Lab `mycpu.common.Csr`. */
object Csr {
  val Mvendorid     = 0xf11
  val Marchid       = 0xf12
  val Mimpid        = 0xf13
  val Mhartid       = 0xf14
  val Mconfigptr    = 0xf15
  val Mstatus       = 0x300
  val Misa          = 0x301
  val Mie           = 0x304
  val Mtvec         = 0x305
  val Mstatush      = 0x310
  val Mcountinhibit = 0x320
  val Mscratch      = 0x340
  val Mepc          = 0x341
  val Mcause        = 0x342
  val Mtval         = 0x343
  val Mip           = 0x344
  val Mcycle        = 0xb00
  val Minstret      = 0xb02
  val Mcycleh       = 0xb80
  val Minstreth     = 0xb82
  val Cycle         = 0xc00
  val Time          = 0xc01
  val Instret       = 0xc02
  val Cycleh        = 0xc80
  val Timeh         = 0xc81
  val Instreth      = 0xc82

  def mhpmcounter(n: Int): Int  = 0xb00 + n
  def mhpmcounterh(n: Int): Int = 0xb80 + n
  def mhpmevent(n: Int): Int    = 0x320 + n
}
