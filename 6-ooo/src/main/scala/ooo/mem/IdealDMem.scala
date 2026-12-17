// SPDX-License-Identifier: MIT
package ooo.mem

import chisel3._
import chisel3.util._

/** Data-memory read: addr in; data out. When [[IdealDMem]] uses delayed reads,
  * `respValid` is high only when `data` matches the outstanding request.
  */
class DMemReadPort extends Bundle {
  val addr      = Input(UInt(32.W))
  val reqValid  = Input(Bool()) // latch a new request when delayed; ignored if latency 0
  val data      = Output(UInt(32.W)) // 4 bytes starting at addr (little-endian)
  val respValid = Output(Bool())
}

class DMemWritePort extends Bundle {
  val en   = Input(Bool())
  val addr = Input(UInt(32.W))
  val data = Input(UInt(32.W))
  val size = Input(UInt(2.W)) // 0=byte, 1=half, 2=word
}

/** Ideal byte-addressable data memory for early M3/M4 verification.
  * Word-backed with 4-byte little-endian reads (any alignment) and 1-cycle writes.
  *
  * @param readLatencyCycles 0 = combinational read (`respValid` always true);
  *   N>0 = single outstanding pipelined read, data Valid after N cycles (D-064 test miss model).
  */
class IdealDMem(
    val sizeBytes: Int = 8192,
    val baseAddr: BigInt = 0x80000000L,
    val initBytes: Seq[Int] = Seq.empty,
    val readLatencyCycles: Int = 0
) extends Module {
  require(isPow2(sizeBytes) && sizeBytes >= 16)
  require(readLatencyCycles >= 0)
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
  /** Loader (D-095): writes two words at once, for a test bench while the core is not active. */
  val init = IO(Flipped(Valid(new MemInit)))
  when(init.valid) {
    val w = (init.bits.addr - baseAddr.U)(wIdxBit + 1, 2) & ~1.U(wIdxBit.W)
    mem(w)       := init.bits.data(31, 0)
    mem(w + 1.U) := init.bits.data(63, 32)
  }

  def readWord(addr: UInt): UInt = {
    val rOff  = addr - baseAddr.U
    val rwIdx = rOff(wIdxBit + 1, 2)
    val rBo   = rOff(1, 0)
    val w0    = mem(rwIdx)
    val w1    = mem((rwIdx + 1.U)(wIdxBit - 1, 0))
    val cat64 = Cat(w1, w0)
    (cat64 >> (rBo << 3))(31, 0)
  }

  if (readLatencyCycles == 0) {
    io.read.data      := readWord(io.read.addr)
    io.read.respValid := true.B
  } else {
    val busy    = RegInit(false.B)
    val count   = RegInit(0.U(log2Ceil(readLatencyCycles + 1).W))
    val savedAddr = Reg(UInt(32.W))
    val respPulse = WireDefault(false.B)

    when(busy) {
      when(count === (readLatencyCycles - 1).U) {
        busy      := false.B
        respPulse := true.B
      }.otherwise {
        count := count + 1.U
      }
    }.elsewhen(io.read.reqValid) {
      busy      := true.B
      count     := 0.U
      savedAddr := io.read.addr
    }

    io.read.respValid := respPulse
    io.read.data      := Mux(respPulse, readWord(savedAddr), 0.U)
  }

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
