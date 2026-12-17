// SPDX-License-Identifier: MIT
package ooo.mem

import chisel3._
import chisel3.util._

class MemEntryReq extends Bundle {
  val addr  = UInt(32.W) // byte address; the low 3 bits are ignored (one 64-bit entry)
  val write = Bool()
  val data  = UInt(64.W)
}

/** A write of one entry from outside the core, before it runs (D-094: tests load programs at run time). */
class MemInit extends Bundle {
  val addr = UInt(32.W)
  val data = UInt(64.W)
  /** With the ideal caches (D-095): to the data memory, else to the instruction memory. One main memory
    * takes both. */
  val dataSide = Bool()
}

class MemEntryResp(val serialBits: Int) extends Bundle {
  val data   = UInt(64.W)
  val serial = UInt(serialBits.W)
}

/** Main memory with RSD's timing (`Memory.sv` with `MemoryLatencySimulator.sv`, fixed delay as the spec's
  * Method asks: `MEM_LATENCY_SIM_LATENCY_FLUCTUATION_RANGE` = 1). One 64-bit entry per request.
  *
  *  - A request is taken when `req.ready` (RSD `!memAccessBusy`); after a read or a write it is busy for
  *    2 cycles (`MEMORY_READ_PROCESS_LATENCY`, `MEMORY_WRITE_PROCESS_LATENCY`).
  *  - Taken in cycle t: the array is read or written in t + 1 (the request leaves the latency queue);
  *    read data comes out in t + 7 (`resp`, with the serial the request got), through RSD's block RAM
  *    and its 5-stage read pipeline; a write is reported done in t + 4 (`writeDone`).
  *  - `nextSerial` / `nextWriteSerial`: the serial the next read / write gets (RSD `nextMemReadSerial`).
  *
  * @param bytes size (a power of two); addresses wrap
  * @param base  address of entry 0
  * @param init  initial bytes from `base`
  */
class MainMemory(val bytes: Int, val base: BigInt, init: Seq[Int] = Seq.empty, val serialBits: Int = 2)
    extends Module {
  require(isPow2(bytes) && bytes >= 8)
  val entries  = bytes / 8
  val idxBits  = log2Ceil(entries)
  val io = IO(new Bundle {
    val req             = Flipped(Decoupled(new MemEntryReq))
    val resp            = Valid(new MemEntryResp(serialBits))
    val writeDone       = Valid(UInt(serialBits.W))
    val nextSerial      = Output(UInt(serialBits.W))
    val nextWriteSerial = Output(UInt(serialBits.W))
    /** Loader: writes an entry at once, for a test bench while the core is not active (D-094). */
    val init            = Flipped(Valid(new MemInit))
  })

  private def entryOf(e: Int): BigInt =
    (0 until 8).map(b => BigInt(if (8 * e + b < init.length) init(8 * e + b) & 0xff else 0) << (8 * b)).sum
  /** Up to 64 KiB, registers with the image as reset value; a larger memory (a program's 4 MiB RAM, loaded
    * through `init`) is an array with no reset value, which the simulator holds as such. */
  private val big = bytes > 65536
  require(!big || init.isEmpty, "a memory over 64 KiB is filled through `init`")
  private val regs = if (big) None else Some(RegInit(VecInit((0 until entries).map(e => entryOf(e).U(64.W)))))
  private val arr  = if (big) Some(Mem(entries, UInt(64.W))) else None
  private def write(i: UInt, d: UInt): Unit = if (big) arr.get(i) := d else regs.get(i) := d
  private def read(i: UInt): UInt          = if (big) arr.get(i) else regs.get(i)
  def index(a: UInt): UInt = (a - base.U)(idxBits + 2, 3)

  val busy = RegInit(0.U(2.W))
  io.req.ready := busy === 0.U
  val take = io.req.fire
  busy := Mux(take, 2.U, Mux(busy =/= 0.U, busy - 1.U, 0.U))

  val rSerial = RegInit(0.U(serialBits.W))
  val wSerial = RegInit(0.U(serialBits.W))
  io.nextSerial      := rSerial
  io.nextWriteSerial := wSerial
  when(take && !io.req.bits.write)(rSerial := rSerial + 1.U)
  when(take && io.req.bits.write)(wSerial := wSerial + 1.U)

  // t + 1: the request leaves the latency queue and reaches the array.
  val s1     = RegNext(take, false.B)
  val s1Req  = RegNext(io.req.bits)
  val s1Ser  = RegNext(Mux(io.req.bits.write, wSerial, rSerial))
  when(s1 && s1Req.write)(write(index(s1Req.addr), s1Req.data))
  when(io.init.valid)(write(index(io.init.bits.addr), io.init.bits.data))
  val s1Data = read(index(s1Req.addr))

  // t + 2 .. t + 7: the block RAM's output register, then the 5-stage read pipeline.
  class Stage extends Bundle {
    val read   = Bool()
    val write  = Bool()
    val data   = UInt(64.W)
    val serial = UInt(serialBits.W)
  }
  val s2 = Wire(new Stage)
  s2.read   := RegNext(s1 && !s1Req.write, false.B)
  s2.write  := RegNext(s1 && s1Req.write, false.B)
  s2.data   := RegNext(s1Data)
  s2.serial := RegNext(s1Ser)
  val pipe = (0 until 5).scanLeft(s2)((prev, _) => RegNext(prev, 0.U.asTypeOf(new Stage)))
  io.resp.valid       := pipe(5).read
  io.resp.bits.data   := pipe(5).data
  io.resp.bits.serial := pipe(5).serial
  io.writeDone.valid  := pipe(2).write
  io.writeDone.bits   := pipe(2).serial
}
