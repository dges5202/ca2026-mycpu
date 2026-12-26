// SPDX-License-Identifier: MIT
package ooo.exec

import chisel3._
import chisel3.util._
import ooo.common.{LutRamWrite, MultiWriteRam}
import ooo.config.CoreConfig

class PrfReadPort(implicit c: CoreConfig) extends Bundle {
  val addr = Input(UInt(c.prfIdxBits.W))
  val data = Output(UInt(32.W))
  /** The register holds its value: false from allocation until its first write (ADR-0006). */
  val valid = Output(Bool())
}

class PrfWritePort(implicit c: CoreConfig) extends Bundle {
  val en   = Input(Bool())
  val addr = Input(UInt(c.prfIdxBits.W))
  val data = Input(UInt(32.W))
}

/** Parameterized Physical Register File with scoreboard ready bits.
  * Physical register 0 is hardwired to 0 and always ready.
  * Architectural registers 0..31 start ready at reset.
  * Two bits per register: `ready` is the scheduler's view and may be set early through `wake`, before
  * the data exists; `valid` is true only once the register has been written. A consumer woken for
  * data that did not arrive reads `valid = false` and is replayed (ADR-0006).
  */
class PhysicalRegFile(
    val readPorts: Int,
    val writePorts: Int,
    val bypass: Boolean = true,
    val wakePorts: Int = 2
)(implicit c: CoreConfig) extends Module {
  val readySetPorts: Int = wakePorts + writePorts
  val io = IO(new Bundle {
    val read       = Vec(readPorts, new PrfReadPort)
    val write      = Vec(writePorts, new PrfWritePort)
    // Scoreboard: clear on dispatch (new prd allocated), set on writeback
    val allocClear = Input(Vec(c.renameWidth, Valid(UInt(c.prfIdxBits.W))))
    /** Set `ready` without writing data (wakeup by known latency, D-019). */
    val wake       = Input(Vec(wakePorts, Valid(UInt(c.prfIdxBits.W))))
    val readyMask  = Output(UInt(c.physRegs.W))
    /** Every register that `ready` is set for in this cycle (`wake`, then `write`), for the IQ's own ready bits:
      * `readyMask` in the next cycle is `readyMask & ~allocClear | readySet` (D-155). */
    val readySet   = Output(Vec(wakePorts + writePorts, Valid(UInt(c.prfIdxBits.W))))
  })

  // LUT RAM with a live value table (D-118, as RSD), which a reset does not clear. A register keeps reading 0 from reset
  // until its first write, as with the flip-flops before.
  private val regs = MultiWriteRam(c.physRegs, 32, io.read.map(_.addr), io.write.map { p =>
    val w = Wire(Valid(new LutRamWrite(c.physRegs, 32)))
    w.valid     := p.en && p.addr =/= 0.U
    w.bits.addr := p.addr
    w.bits.data := p.data
    w
  }, clock)

  // Lower 32 physical regs are initial arch map (ready at reset); p0 always ready.
  val initReady = ((BigInt(1) << c.archRegs) - 1).U(c.physRegs.W)
  val ready     = RegInit(initReady)

  val valid     = RegInit(initReady)
  val zero      = RegInit(VecInit(Seq.fill(c.physRegs)(true.B)))
  for (w <- io.write; i <- 1 until c.physRegs) when(w.en && w.addr === i.U)(zero(i) := false.B)

  // Combinational read (optional same-cycle write bypass)
  for (r <- 0 until readPorts) {
    val addr = io.read(r).addr
    var d    = Mux(addr === 0.U || zero(addr), 0.U(32.W), regs(r))
    var v    = valid(addr)
    val fwd = if (bypass) 0 until writePorts else Nil
    for (w <- fwd) {
      val hit = io.write(w).en && io.write(w).addr === addr && addr =/= 0.U
      d = Mux(hit, io.write(w).data, d)
      v = v || hit
    }
    io.read(r).data  := d
    io.read(r).valid := v
  }

  // Synchronous write + scoreboard update
  var nextReady = ready
  var nextValid = valid
  for (i <- 0 until c.renameWidth) {
    val clr = io.allocClear(i)
    val clrMask = ~(1.U(c.physRegs.W) << clr.bits)(c.physRegs - 1, 0)
    nextReady = Mux(clr.valid && clr.bits =/= 0.U, nextReady & clrMask, nextReady)
    nextValid = Mux(clr.valid && clr.bits =/= 0.U, nextValid & clrMask, nextValid)
  }
  for (i <- 0 until wakePorts) {
    val s = io.wake(i)
    val setMask = (1.U(c.physRegs.W) << s.bits)(c.physRegs - 1, 0)
    nextReady = Mux(s.valid && s.bits =/= 0.U, nextReady | setMask, nextReady)
  }
  for (w <- 0 until writePorts) {
    val wp = io.write(w)
    val setMask = (1.U(c.physRegs.W) << wp.addr)(c.physRegs - 1, 0)
    nextReady = Mux(wp.en && wp.addr =/= 0.U, nextReady | setMask, nextReady)
    nextValid = Mux(wp.en && wp.addr =/= 0.U, nextValid | setMask, nextValid)
  }
  ready := nextReady | 1.U(c.physRegs.W) // p0 always ready
  for ((s, i) <- io.wake.zipWithIndex) {
    io.readySet(i).valid := s.valid && s.bits =/= 0.U
    io.readySet(i).bits  := s.bits
  }
  for ((w, i) <- io.write.zipWithIndex) {
    io.readySet(wakePorts + i).valid := w.en && w.addr =/= 0.U
    io.readySet(wakePorts + i).bits  := w.addr
  }
  valid := nextValid | 1.U(c.physRegs.W)
  io.readyMask := ready
}
