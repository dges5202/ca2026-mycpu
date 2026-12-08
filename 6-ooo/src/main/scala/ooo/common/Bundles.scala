// SPDX-License-Identifier: MIT
package ooo.common

import chisel3._
import chisel3.util._
import ooo.config.CoreConfig

/** One instruction leaving fetch (before decode). */
class FetchedInst extends Bundle {
  val pc    = UInt(32.W)
  val inst  = UInt(32.W)
  val fault = Bool()
}

/** Decoded architectural fields + control (filled further along the pipe). */
class MicroOp(implicit c: CoreConfig) extends Bundle {
  val valid     = Bool()
  val pc        = UInt(32.W)
  val inst      = UInt(32.W)
  val fault     = Bool()
  val lrs1      = UInt(5.W)
  val lrs2      = UInt(5.W)
  val lrd       = UInt(5.W)
  val hasRs1    = Bool()
  val hasRs2    = Bool()
  val hasRd     = Bool()
  val serialize = Bool()
  val isBranch  = Bool()
  val isJal     = Bool()
  val isJalr    = Bool()
  val isCall    = Bool()
  val isReturn  = Bool()
  val robTag    = UInt(c.robTagBits.W)
  val prs1      = UInt(c.prfIdxBits.W)
  val prs2      = UInt(c.prfIdxBits.W)
  val prd       = UInt(c.prfIdxBits.W)
  val stalePrd  = UInt(c.prfIdxBits.W)
}

class Redirect extends Bundle {
  val valid  = Bool()
  val target = UInt(32.W)
}

class CommitRecord(implicit c: CoreConfig) extends Bundle {
  val valid  = Bool()
  val pc     = UInt(32.W)
  val robTag = UInt(c.robTagBits.W)
  val prd    = UInt(c.prfIdxBits.W)
  val freeStale = Bool()
  val stalePrd  = UInt(c.prfIdxBits.W)
}
