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
  * Word-backed (fast Verilator elaboration) with 0-cycle combinational 4-byte read
  * (any byte alignment) and 1-cycle synchronous byte/half/word write.
  */
class IdealDMem(
    val sizeBytes: Int = 8192,
    val baseAddr: BigInt = 0x80000000L,
    val initBytes: Seq[Int] = Seq.empty
) extends Module {
  require(isPow2(sizeBytes) && sizeBytes >= 16)
  val io = IO(new Bundle {
    val read  = new DMemReadPort
    val write = new DMemWritePort
  })

  val nWords  = sizeBytes / 4
  val wIdxBit = log2Ceil(nWords)
  val initWords = (0 until nWords).map { w =>
    val b0 = if (4 * w < initBytes.length) initBytes(4 * w) & 0xff else 0
    val b1 = if (4 * w + 1 < initBytes.length) initBytes(4 * w + 1) & 0xff else 0
    val b2 = if (4 * w + 2 < initBytes.length) initBytes(4 * w + 2) & 0xff else 0
    val b3 = if (4 * w + 3 < initBytes.length) initBytes(4 * w + 3) & 0xff else 0
    (BigInt(b0) | (BigInt(b1) << 8) | (BigInt(b2) << 16) | (BigInt(b3) << 24)).U(32.W)
  }
  val mem = RegInit(VecInit(initWords))

  // Combinational 4-byte read at arbitrary byte offset
  val rOff  = io.read.addr - baseAddr.U
  val rwIdx = rOff(wIdxBit + 1, 2)
  val rBo   = rOff(1, 0)
  val w0    = mem(rwIdx)
  val w1    = mem((rwIdx + 1.U)(wIdxBit - 1, 0))
  val cat64 = Cat(w1, w0)
  io.read.data := (cat64 >> (rBo << 3))(31, 0)

  // Synchronous byte/half/word write (supports aligned accesses; riscv-tests rv32ui are aligned)
  val wOff  = io.write.addr - baseAddr.U
  val wwIdx = wOff(wIdxBit + 1, 2)
  val wBo   = wOff(1, 0)
  when(io.write.en) {
    val oldW = mem(wwIdx)
    val bytes = VecInit((0 until 4).map(i => oldW(8 * (i + 1) - 1, 8 * i)))
    when(io.write.size === 0.U) {
      bytes(wBo) := io.write.data(7, 0)
    }.elsewhen(io.write.size === 1.U) {
      bytes(wBo)       := io.write.data(7, 0)
      bytes(wBo + 1.U) := io.write.data(15, 8)
    }.otherwise {
      bytes(0) := io.write.data(7, 0)
      bytes(1) := io.write.data(15, 8)
      bytes(2) := io.write.data(23, 16)
      bytes(3) := io.write.data(31, 24)
    }
    mem(wwIdx) := Cat(bytes(3), bytes(2), bytes(1), bytes(0))
  }
}
