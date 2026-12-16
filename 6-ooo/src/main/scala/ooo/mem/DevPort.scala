// SPDX-License-Identifier: MIT
package ooo.mem

import chisel3._
import chisel3.util._
import ooo.common.MemMap

class DevReq extends Bundle {
  val addr  = UInt(32.W)
  val write = Bool()
  val data  = UInt(32.W)
  val size  = UInt(2.W) // 0=byte, 1=half, 2=word
}

/** Uncached device port (UART, CLINT, SimCtrl; spec "Devices"), one request at a time. A write is done
  * when `req` fires. A read answers on `resp` one or more cycles after `req` fires, with the 4 bytes
  * that start at `addr` (as [[DMemReadPort]]). The LSQ sends a device load only when it is the ROB head
  * with no older store left in the SQ, and a store only after it has committed, so no device access is
  * speculative and all of them are in program order.
  */
class DevPort extends Bundle {
  val req  = Decoupled(new DevReq)
  val resp = Flipped(Valid(UInt(32.W)))
}

object DevPort {
  private def in(a: UInt, base: Long, size: Long): Bool = a >= base.U && a < (base + size).U

  def isDevice(a: UInt): Bool =
    in(a, MemMap.clintBase, MemMap.clintSize) || in(a, MemMap.uartBase, MemMap.uartSize) ||
      in(a, MemMap.simCtrlBase, MemMap.simCtrlSize)
}
