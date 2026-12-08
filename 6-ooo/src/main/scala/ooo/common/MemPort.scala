// SPDX-License-Identifier: MIT
package ooo.common

import chisel3._
import chisel3.util._

/** Bootcamp-style memory port: Decoupled request, Valid response (ordered, any latency ≥ 0). */
class MemReq extends Bundle {
  val addr  = UInt(32.W)
  val wdata = UInt(32.W)
  val wstrb = UInt(4.W)
}

class MemResp extends Bundle {
  val rdata = UInt(32.W)
  val fault = Bool()
}

class MemPort extends Bundle {
  val req  = Decoupled(new MemReq)
  val resp = Flipped(Valid(new MemResp))
}
