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
  /** First instruction fetched after a device-load refetch: renamed as a serialized op (D-092). */
  val serial = Bool()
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
  /** A load fetched again after a device-load refetch: renamed alone, and may access a device (D-092). */
  val devSerial = Bool()
  val exception = Bool() // decode-time trap candidate (ecall/ebreak) or later illegal CSR
  val cause     = UInt(5.W)
  val isBranch  = Bool()
  val isJal     = Bool()
  val isJalr    = Bool()
  val isCall    = Bool()
  val isReturn  = Bool()
  val isCsr     = Bool()
  val isMret    = Bool()
  val isWfi     = Bool()
  val isFence   = Bool()
  val jalTarget = UInt(32.W) // PC+imm for jal; 0 otherwise
  val predTaken = Bool()
  val predTarget = UInt(32.W)
  val predValid = Bool() // BTB hit at fetch
  val btbMisp   = Bool() // decode corrected its prediction (counted at commit)
  val ghSnap    = UInt(c.historyBits.W)
  val phtPrev   = UInt(2.W) // PHT counter read at fetch; WB writes it +-1 (RSD `phtPrevValue`); TAGE: the provider
  val robTag    = UInt(c.robTagBits.W)
  val prs1      = UInt(c.prfIdxBits.W)
  val prs2      = UInt(c.prfIdxBits.W)
  val prd       = UInt(c.prfIdxBits.W)
  val stalePrd  = UInt(c.prfIdxBits.W)
  val isComplex = Bool() // RV32M (mul/div): issues only on the complex lane
  val isDivOp   = Bool() // RV32M div/rem
  val mdpWait   = Bool() // dependence predictor: load waits for all older store addresses (D-015)
  val lsqIdx    = UInt(c.lsqIdxBits.W) // its LQ entry (a load) or SQ entry (a store), set at dispatch (D-135)

  // Issue class (D-079 slice 00c). Serialize ops (CSR, mret, wfi, fence) use the load lane, as in RSD.
  def isLoad: Bool     = inst(6, 0) === "b0000011".U
  def isStore: Bool    = inst(6, 0) === "b0100011".U
  def onLoadLane: Bool = isLoad || serialize
  def onIntLane: Bool  = !isComplex && !isStore && !onLoadLane
}

class Redirect extends Bundle {
  val valid  = Bool()
  val target = UInt(32.W)
}

/** One ROB-walk undo step (ADR-0002). */
class UndoRecord(implicit c: CoreConfig) extends Bundle {
  val valid    = Bool()
  val lrd      = UInt(5.W)
  val stalePrd = UInt(c.prfIdxBits.W) // restore map(lrd) ← stalePrd
  val prd      = UInt(c.prfIdxBits.W) // return to free list
}

class CommitRecord(implicit c: CoreConfig) extends Bundle {
  val valid     = Bool()
  val pc        = UInt(32.W)
  val inst      = UInt(32.W)
  val robTag    = UInt(c.robTagBits.W)
  val lrd       = UInt(5.W)
  val prd       = UInt(c.prfIdxBits.W)
  val freeStale = Bool()
  val stalePrd  = UInt(c.prfIdxBits.W)
  val lsqIdx    = UInt(c.lsqIdxBits.W) // its LQ or SQ entry, for a load or a store (D-135)
}

class RasSnapshot(implicit c: CoreConfig) extends Bundle {
  val stack = Vec(c.rasEntries, UInt(32.W))
  val sp    = UInt(log2Ceil(c.rasEntries).W)
}
