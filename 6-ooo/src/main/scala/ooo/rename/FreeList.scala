// SPDX-License-Identifier: MIT
package ooo.rename

import chisel3._
import chisel3.util._
import ooo.common.{LutRam, LutRamWrite}
import ooo.config.CoreConfig

/** Physical register free list: a queue in LUT RAM, as RSD's `FreeList`. Arch regs start mapped 1:1; the queue starts
  * with physRegs[archRegs..). x0 is never free. Tag selection is combinational; `commit` applies the pop.
  *
  * The queue is `banks` LUT RAMs side by side, so that the `renameWidth` entries after the head and the `commitWidth`
  * entries after the tail are in different ones. After a reset it is filled one row a cycle (the caches take longer).
  *
  * A register that a commit frees can be taken in the same cycle: it goes in at the tail, and the head passes it when
  * the queue held too few. An undo walk gives back the registers that rename took last, in the reverse order, so it moves
  * the head back over them; they are still in the queue's memory, since the tail reaches them only when every register
  * is free. Rename waits during an undo walk.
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

  val pool     = c.physRegs - c.archRegs
  val banks    = 1 << log2Ceil(c.renameWidth max c.commitWidth max 2)
  val cap      = 1 << log2Ceil(pool max banks * 2)
  val rows     = cap / banks
  val ptrBits  = log2Ceil(cap)
  val bankBits = log2Ceil(banks)

  val head    = RegInit(0.U(ptrBits.W))
  val tail    = RegInit((pool % cap).U(ptrBits.W))
  val count   = RegInit(pool.U((ptrBits + 1).W))
  val init    = RegInit(true.B)
  val initRow = RegInit(0.U(log2Ceil(rows).W))
  when(init) {
    initRow := initRow + 1.U
    when(initRow === (rows - 1).U)(init := false.B)
  }

  private val freed    = (0 until c.commitWidth).map(i => io.freeFire(i) && io.freePrd(i) =/= 0.U)
  private val restored = io.restorePush.map(p => p.valid && p.bits =/= 0.U)
  val nFreed    = PopCount(freed)
  val nRestored = PopCount(restored)
  // this cycle's freed registers, in order
  private val freedPrd = VecInit((0 until c.commitWidth).map { n =>
    MuxCase(0.U(c.prfIdxBits.W), (0 until c.commitWidth).map { i =>
      (freed(i) && PopCount(freed.take(i)) === n.U) -> io.freePrd(i)
    })
  })

  // Entry k after the head (k < banks) is in bank (head + k) % banks; entry n after the tail likewise.
  private def bankOf(p: UInt): UInt = if (bankBits == 0) 0.U else p(bankBits - 1, 0)
  private def rowOf(p: UInt): UInt = p(ptrBits - 1, bankBits)
  private val atHead = Wire(Vec(banks, UInt(c.prfIdxBits.W))) // entry k after the head
  private val bankRd = (0 until banks).map { b =>
    val k  = (b.U(bankBits.W) - bankOf(head))(bankBits - 1, 0) // this bank holds entry k after the head
    val n  = (b.U(bankBits.W) - bankOf(tail))(bankBits - 1, 0) // and is written with freed register n
    val wr = Wire(Valid(new LutRamWrite(rows, c.prfIdxBits)))
    wr.valid     := init || n < nFreed
    wr.bits.addr := Mux(init, initRow, rowOf(tail + n))
    wr.bits.data := Mux(init, ((c.archRegs + b).U +& initRow * banks.U)(c.prfIdxBits - 1, 0), freedPrd(n))
    val rd = LutRam(rows, c.prfIdxBits, Seq(rowOf(head + k)), wr, clock).head
    (k, rd)
  }
  for (k <- 0 until banks) atHead(k) := Mux1H(bankRd.map { case (kb, rd) => (kb === k.U) -> rd })

  val need = PopCount(io.allocReq.asUInt)
  io.allocOk := !init && count +& nFreed +& nRestored >= need

  for (i <- 0 until c.renameWidth) {
    val rank = PopCount(io.allocReq.take(i)) // allocations before this one
    val old  = count > rank
    io.allocPrd(i) := Mux(old, atHead(rank), freedPrd((rank - count)(log2Ceil(c.commitWidth max 2) - 1, 0)))
  }
  private val popped = Mux(io.commit, need, 0.U)
  assert(!(io.commit && need =/= 0.U && restored.reduce(_ || _)), "rename during an undo walk")
  assert(!(init && (io.commit || freed.reduce(_ || _))), "the free list is used while it is filled")
  assert(count +& nFreed +& nRestored <= pool.U, "more free registers than the pool")

  head  := head + popped - nRestored
  tail  := tail + nFreed
  count := count + nFreed + nRestored - popped
}
