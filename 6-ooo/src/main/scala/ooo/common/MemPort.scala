// SPDX-License-Identifier: MIT
package ooo.common

import chisel3._
import chisel3.util._

/** Word memory port (Decoupled request, Valid response). */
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

/** I$ line port: address is line-aligned; data is `lineBytes` wide. */
class LineMemReq extends Bundle {
  val addr = UInt(32.W)
}

class LineMemResp(lineBytes: Int) extends Bundle {
  val data  = UInt((lineBytes * 8).W)
  val fault = Bool()
}

class LineMemPort(val lineBytes: Int) extends Bundle {
  val req  = Decoupled(new LineMemReq)
  val resp = Flipped(Valid(new LineMemResp(lineBytes)))
}
