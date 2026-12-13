// SPDX-License-Identifier: MIT
package ooo.exec

import chisel3._
import chisel3.util._
import ooo.config.CoreConfig

class PrfReadPort(implicit c: CoreConfig) extends Bundle {
  val addr = Input(UInt(c.prfIdxBits.W))
  val data = Output(UInt(32.W))
}

class PrfWritePort(implicit c: CoreConfig) extends Bundle {
  val en   = Input(Bool())
  val addr = Input(UInt(c.prfIdxBits.W))
  val data = Input(UInt(32.W))
}

/** Parameterized Physical Register File with scoreboard ready bits.
  * Physical register 0 is hardwired to 0 and always ready.
  * Architectural registers 0..31 start ready at reset.
  * `bypassWrites` lists write ports forwarded to same-cycle reads when `bypass` is false
  * (only ports whose data does not depend on this cycle's reads, or a loop forms).
  */
class PhysicalRegFile(
    val readPorts: Int,
    val writePorts: Int,
    val bypass: Boolean = true,
    val bypassWrites: Seq[Int] = Nil
)(implicit c: CoreConfig) extends Module {
  val io = IO(new Bundle {
    val read       = Vec(readPorts, new PrfReadPort)
    val write      = Vec(writePorts, new PrfWritePort)
    // Scoreboard: clear on dispatch (new prd allocated), set on writeback
    val allocClear = Input(Vec(c.renameWidth, Valid(UInt(c.prfIdxBits.W))))
    /** Speculative ready set (load hit assumption, D-078); no data write. */
    val specSet    = Input(Vec(2, Valid(UInt(c.prfIdxBits.W))))
    /** Force clear ready (load miss before real WB; replayed writers). */
    val forceClear = Input(Vec(c.renameWidth + 2, Valid(UInt(c.prfIdxBits.W))))
    val readyMask  = Output(UInt(c.physRegs.W))
  })

  val regs = RegInit(VecInit(Seq.fill(c.physRegs)(0.U(32.W))))

  // Lower 32 physical regs are initial arch map (ready at reset); p0 always ready.
  val initReady = ((BigInt(1) << c.archRegs) - 1).U(c.physRegs.W)
  val ready     = RegInit(initReady)

  // Combinational read (optional same-cycle write bypass)
  for (r <- 0 until readPorts) {
    val addr = io.read(r).addr
    var d    = Mux(addr === 0.U, 0.U(32.W), regs(addr))
    val fwd = if (bypass) 0 until writePorts else bypassWrites
    for (w <- fwd) {
      d = Mux(io.write(w).en && io.write(w).addr === addr && addr =/= 0.U, io.write(w).data, d)
    }
    io.read(r).data := d
  }

  // Synchronous write + scoreboard update
  var nextReady = ready
  for (i <- 0 until c.renameWidth) {
    val clr = io.allocClear(i)
    val clrMask = ~(1.U(c.physRegs.W) << clr.bits)(c.physRegs - 1, 0)
    nextReady = Mux(clr.valid && clr.bits =/= 0.U, nextReady & clrMask, nextReady)
  }
  for (i <- 0 until io.forceClear.length) {
    val clr = io.forceClear(i)
    val clrMask = ~(1.U(c.physRegs.W) << clr.bits)(c.physRegs - 1, 0)
    nextReady = Mux(clr.valid && clr.bits =/= 0.U, nextReady & clrMask, nextReady)
  }
  for (i <- 0 until 2) {
    val s = io.specSet(i)
    val setMask = (1.U(c.physRegs.W) << s.bits)(c.physRegs - 1, 0)
    nextReady = Mux(s.valid && s.bits =/= 0.U, nextReady | setMask, nextReady)
  }
  for (w <- 0 until writePorts) {
    val wp = io.write(w)
    when(wp.en && wp.addr =/= 0.U) {
      regs(wp.addr) := wp.data
    }
    val setMask = (1.U(c.physRegs.W) << wp.addr)(c.physRegs - 1, 0)
    nextReady = Mux(wp.en && wp.addr =/= 0.U, nextReady | setMask, nextReady)
  }
  ready := nextReady | 1.U(c.physRegs.W) // p0 always ready
  io.readyMask := ready
}
