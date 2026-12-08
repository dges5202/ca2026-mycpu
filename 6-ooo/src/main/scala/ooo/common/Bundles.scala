// SPDX-License-Identifier: MIT
package ooo.common

import chisel3._
import ooo.config.CoreConfig

/** Placeholder micro-op carried through the OoO pipeline (fields filled in later milestones). */
class MicroOp(implicit c: CoreConfig) extends Bundle {
  val valid     = Bool()
  val pc        = UInt(32.W)
  val inst      = UInt(32.W)
  val robTag    = UInt(c.robTagBits.W)
  val prs1      = UInt(c.prfIdxBits.W)
  val prs2      = UInt(c.prfIdxBits.W)
  val prd       = UInt(c.prfIdxBits.W)
  val stalePrd  = UInt(c.prfIdxBits.W)
  val serialize = Bool()
}

class Redirect(implicit c: CoreConfig) extends Bundle {
  val valid  = Bool()
  val robTag = UInt(c.robTagBits.W)
  val target = UInt(32.W)
}

class CommitRecord(implicit c: CoreConfig) extends Bundle {
  val valid = Bool()
  val pc    = UInt(32.W)
  val robTag = UInt(c.robTagBits.W)
}
