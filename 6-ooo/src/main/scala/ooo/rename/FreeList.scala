// SPDX-License-Identifier: MIT
package ooo.rename

import chisel3._
import chisel3.util._
import ooo.config.CoreConfig

/** Physical register free list. Arch regs start mapped 1:1; free pool is physRegs[archRegs..).
  * x0 is never free. Tag selection is combinational; `commit` applies the pop.
  *
  * A register that a commit frees can be taken in the same cycle. The commit is known late in the cycle, so the registers
  * to take are chosen from the free ones at the start of the cycle, and a just freed one only when those are too few.
  */
class FreeList(implicit c: CoreConfig) extends Module {
  require(c.physRegs - c.archRegs >= c.renameWidth)

  val io = IO(new Bundle {
    val allocReq    = Input(Vec(c.renameWidth, Bool()))
    val commit      = Input(Bool()) // apply pops for asserted allocReq
    val allocPrd    = Output(Vec(c.renameWidth, UInt(c.prfIdxBits.W)))
    val allocOk     = Output(Bool())
    val freeFire    = Input(Vec(c.commitWidth, Bool()))
    val freePrd     = Input(Vec(c.commitWidth, UInt(c.prfIdxBits.W)))
    val restorePush = Input(Vec(c.renameWidth, Valid(UInt(c.prfIdxBits.W))))
  })

  private val initMask: BigInt = {
    var m = BigInt(0)
    for (i <- c.archRegs until c.physRegs) m |= (BigInt(1) << i)
    m
  }
  val freeBits = RegInit(initMask.U(c.physRegs.W))

  val count = RegInit(PopCount(initMask.U(c.physRegs.W))) // PopCount(freeBits)

  private val freed    = (0 until c.commitWidth).map(i => io.freeFire(i) && io.freePrd(i) =/= 0.U)
  private val restored = io.restorePush.map(p => p.valid && p.bits =/= 0.U)
  private def bit(v: Bool, prd: UInt): UInt = Mux(v, UIntToOH(prd, c.physRegs), 0.U(c.physRegs.W))
  private val mask = (freeBits +: freed.zip(io.freePrd).map { case (v, p) => bit(v, p) }) ++
    restored.zip(io.restorePush).map { case (v, p) => bit(v, p.bits) }
  private val free = mask.reduce(_ | _)

  val need   = PopCount(io.allocReq.asUInt)
  val nAdded = PopCount(freed) +& PopCount(restored)
  io.allocOk := count +& nAdded >= need

  // Up to renameWidth registers that are free at the start of the cycle, from both ends in turn: the first n are
  // different ones if at least n are free.
  private val cand = Wire(Vec(c.renameWidth, UInt(c.physRegs.W))) // one-hot
  for (k <- 0 until c.renameWidth) {
    val left = if (k < 2) freeBits else freeBits & ~cand(k - 2)
    cand(k) := (if (k % 2 == 0) PriorityEncoderOH(left) else Reverse(PriorityEncoderOH(Reverse(left))))
  }
  // Then the ones that this cycle's commits free, in order.
  private val freedPrd = VecInit((0 until c.commitWidth).map { n =>
    MuxCase(0.U(c.prfIdxBits.W), (0 until c.commitWidth).map { i =>
      (freed(i) && PopCount(freed.take(i)) === n.U) -> io.freePrd(i)
    })
  })
  private val takenOh = Wire(Vec(c.renameWidth, UInt(c.physRegs.W)))
  for (i <- 0 until c.renameWidth) {
    val rank = PopCount(io.allocReq.take(i)) // allocations before this one
    val old  = count > rank
    val oh   = Mux1H((0 to i).map(k => (rank === k.U) -> cand(k)))
    val late = freedPrd((rank - count)(log2Ceil(c.commitWidth max 2) - 1, 0))
    io.allocPrd(i) := Mux(old, OHToUInt(oh), late)
    takenOh(i)     := Mux(io.allocReq(i), Mux(old, oh, UIntToOH(late, c.physRegs)), 0.U(c.physRegs.W))
  }
  private val taken = takenOh.reduce(_ | _)
  // Rename waits during an undo walk, so a restored register is never needed in the same cycle.
  assert(!(io.commit && restored.reduce(_ || _) && count +& PopCount(freed) < need), "a restored register taken in the same cycle")
  assert(count === PopCount(freeBits), "free register count")
  assert(!(io.commit && PopCount(taken & free) =/= need), "a register given out that is not free, or twice")

  freeBits := (free & ~Mux(io.commit, taken, 0.U)) & ~1.U(c.physRegs.W)
  count    := count + nAdded - Mux(io.commit, need, 0.U)
}
