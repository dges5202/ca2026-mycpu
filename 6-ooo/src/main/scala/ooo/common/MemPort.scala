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
  /** In the cycle after `resp.valid` (the output of a block RAM). */
  val data  = UInt((lineBytes * 8).W)
  val fault = Bool()
  /** With `data`: for each word, whether it is an instruction that goes through rename alone (`Fetch.serialized`). The
    * I$ finds it for each way before choosing the way, so the hit is not before the decode on the way to the next fetch. */
  val serial = UInt((lineBytes / 4).W)
}

/** Line fetch port. With `lines` > 1 (`fetchMaxLines`) the lines after the requested one come along when they are at hand:
  * `more(k)` says that line k + 1 does, with its data in `moreData` (in the next cycle, as `resp.bits.data`). A line that is missing does not delay the ones before it.
  */
class LineMemPort(val lineBytes: Int, val lines: Int = 1) extends Bundle {
  val req      = Decoupled(new LineMemReq)
  val resp     = Flipped(Valid(new LineMemResp(lineBytes)))
  /** In the cycle after `resp`: the line is there. If not (an I$ miss, found then as in RSD's Fetch stage), the request
    * has to be made again (D-120). */
  val hit      = Input(Bool())
  /** In the cycle after `resp`, as the data: line k + 1 comes along. */
  val more     = Input(Vec(lines - 1, Bool()))
  val moreData = Input(Vec(lines - 1, UInt((lineBytes * 8).W)))
  val moreSerial = Input(Vec(lines - 1, UInt((lineBytes / 4).W))) // as `resp.bits.serial`
}
