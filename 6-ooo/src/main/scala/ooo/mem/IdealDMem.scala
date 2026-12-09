// SPDX-License-Identifier: MIT
package ooo.mem

import chisel3._
import chisel3.util._

class DMemReadPort extends Bundle {
  val addr = Input(UInt(32.W))
  val data = Output(UInt(32.W)) // 4 bytes starting at addr (little-endian)
}

class DMemWritePort extends Bundle {
  val en   = Input(Bool())
  val addr = Input(UInt(32.W))
  val data = Input(UInt(32.W))
  val size = Input(UInt(2.W)) // 0=byte, 1=half, 2=word
}

/** Ideal byte-addressable data memory for early M3/M4 verification.
  * 0-cycle combinational 4-byte read, 1-cycle synchronous write.
  */
class IdealDMem(
    val sizeBytes: Int = 16384,
    val baseAddr: BigInt = 0x80000000L,
    val initBytes: Seq[Int] = Seq.empty
) extends Module {
  require(isPow2(sizeBytes))
  val io = IO(new Bundle {
    val read  = new DMemReadPort
    val write = new DMemWritePort
  })

  val idxBits = log2Ceil(sizeBytes)
  val initVec = (0 until sizeBytes).map { i =>
    val v = if (i < initBytes.length) initBytes(i) & 0xff else 0
    v.U(8.W)
  }
  val mem = RegInit(VecInit(initVec))

  val rOff = (io.read.addr - baseAddr.U)(idxBits - 1, 0)
  val b0   = mem(rOff)
  val b1   = mem((rOff + 1.U)(idxBits - 1, 0))
  val b2   = mem((rOff + 2.U)(idxBits - 1, 0))
  val b3   = mem((rOff + 3.U)(idxBits - 1, 0))
  io.read.data := Cat(b3, b2, b1, b0)

  val wOff = (io.write.addr - baseAddr.U)(idxBits - 1, 0)
  when(io.write.en) {
    mem(wOff) := io.write.data(7, 0)
    when(io.write.size >= 1.U) {
      mem((wOff + 1.U)(idxBits - 1, 0)) := io.write.data(15, 8)
    }
    when(io.write.size >= 2.U) {
      mem((wOff + 2.U)(idxBits - 1, 0)) := io.write.data(23, 16)
      mem((wOff + 3.U)(idxBits - 1, 0)) := io.write.data(31, 24)
    }
  }
}
