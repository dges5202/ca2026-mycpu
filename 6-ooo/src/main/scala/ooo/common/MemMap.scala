// SPDX-License-Identifier: MIT
package ooo.common

/** Memory map shared with Lab MyCPU T3–T5 / D12 (`software/runtime/include/mmio.h`).
  * Sourced from Lab `mycpu.common.MemMap` after T5 PASS (D-076). Offsets use D12 defaults
  * (not Lab `StudentConfig` EX-08 remaps).
  */
object MemMap {
  val bootRomBase: Long = 0x00001000L
  val bootRomSize: Long = 0x1000L
  val clintBase: Long   = 0x02000000L
  val clintSize: Long   = 0x10000L
  val uartBase: Long    = 0x10000000L
  val uartSize: Long    = 0x1000L
  val simCtrlBase: Long = 0x10001000L
  val simCtrlSize: Long = 0x1000L
  val vgaBase: Long     = 0x20000000L
  val vgaSize: Long     = 0x10000L
  val phoneBase: Long   = 0x20100000L
  val phoneSize: Long   = 0x40000L
  val ramBase: Long     = 0x80000000L
  val ramBytes: Int     = 4 << 20

  object Clint {
    val Msip       = 0x0
    val MtimecmpLo = 0x4000
    val MtimecmpHi = 0x4004
    val MtimeLo    = 0xbff8
    val MtimeHi    = 0xbffc
  }

  object Uart {
    val TxData = 0x0
    val RxData = 0x4
    val Status = 0x8
    val Ctrl   = 0xc
  }

  object SimCtrl {
    val Exit      = 0x00
    val Putc      = 0x04
    val CycleLo   = 0x08
    val CycleHi   = 0x0c
    val InstretLo = 0x10
    val InstretHi = 0x14
    val Mark      = 0x18
    val Meip      = 0x1c
  }

  def isDevice(addr: Long): Boolean =
    (addr >= clintBase && addr < clintBase + clintSize) ||
      (addr >= uartBase && addr < uartBase + uartSize) ||
      (addr >= simCtrlBase && addr < simCtrlBase + simCtrlSize)
}
