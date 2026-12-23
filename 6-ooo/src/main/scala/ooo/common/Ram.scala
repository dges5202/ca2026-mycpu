// SPDX-License-Identifier: MIT
package ooo.common

import chisel3._
import chisel3.util._

/** Memories that Vivado maps on the RAMs of the FPGA. They are written in Verilog because the templates matter for that
  * (and for the contents at power-up), and firtool's own memories follow others. Reset does not clear them.
  */

/** Distributed (LUT) RAM: `reads` ports that answer in the same cycle, one write port. Every entry starts as `init`. */
class LutRam(depth: Int, width: Int, reads: Int, init: BigInt = 0) extends ExtModule {
  require(isPow2(depth) && depth >= 2 && init < (BigInt(1) << width))
  private val aw = log2Ceil(depth)
  override def desiredName = s"LutRam_${depth}x${width}_${reads}r_i$init"
  val clock = IO(Input(Clock()))
  val raddr = IO(Input(UInt((reads * aw).W)))
  val rdata = IO(Output(UInt((reads * width).W)))
  val wen   = IO(Input(Bool()))
  val waddr = IO(Input(UInt(aw.W)))
  val wdata = IO(Input(UInt(width.W)))
  setInline(s"$desiredName.sv", s"""// src/main/scala/ooo/common/Ram.scala
    |module $desiredName(
    |  input  clock,
    |  input  [${reads * aw - 1}:0] raddr,
    |  output [${reads * width - 1}:0] rdata,
    |  input  wen,
    |  input  [${aw - 1}:0] waddr,
    |  input  [${width - 1}:0] wdata
    |);
    |  (* ram_style = "distributed" *) reg [${width - 1}:0] mem [0:${depth - 1}];
    |  initial for (int i = 0; i < $depth; i++) mem[i] = $width'd$init;
    |  for (genvar r = 0; r < $reads; r++) begin : g_read
    |    assign rdata[r * $width +: $width] = mem[raddr[r * $aw +: $aw]];
    |  end
    |  always @(posedge clock) if (wen) mem[waddr] <= wdata;
    |endmodule
    |""".stripMargin)
}

object LutRam {
  /** The data read at each address; `write` is the write port. */
  def apply(depth: Int, width: Int, raddr: Seq[UInt], write: Valid[LutRamWrite], clock: Clock, init: BigInt = 0): Seq[UInt] = {
    // A LUT RAM primitive deeper than 64 has one read port besides the write port, and Vivado then gives up on several
    // reads: one copy for each. Vivado takes at most 16 ports on one memory: copies of at most 12 reads.
    val perCopy = if (depth > 64) 1 else raddr.size min 12
    raddr.grouped(perCopy).toSeq.flatMap { rs =>
      val m = Module(new LutRam(depth, width, rs.size, init))
      m.clock := clock
      m.raddr := VecInit(rs.map(a => a.pad(log2Ceil(depth))(log2Ceil(depth) - 1, 0))).asUInt
      m.wen   := write.valid
      m.waddr := write.bits.addr
      m.wdata := write.bits.data
      rs.indices.map(r => m.rdata(width * (r + 1) - 1, width * r))
    }
  }
}

/** LUT RAM with several write ports: a LUT RAM has one, so each port writes its own copy, and a small table in flip-flops says
  * which copy was written last for each address (live value table, as RSD's `DistributedMultiPortRAM`). Of two writes
  * to one address in a cycle the later port counts.
  */
/** After a reset, one entry of each table a cycle is set to its first value, `depth` cycles in all (RSD does it while
  * reset is held). `busy` until then, with the entry `idx`.
  */
object ResetSweep {
  def apply(depth: Int): (Bool, UInt) = {
    val busy = RegInit(true.B)
    val idx  = RegInit(0.U(log2Ceil(depth).W))
    when(busy) {
      idx := idx + 1.U
      when(idx === (depth - 1).U)(busy := false.B)
    }
    (busy, idx)
  }
  /** `w`, or while `busy` the write of `init` to entry `idx` (cut to the table's depth). */
  def write(w: Valid[LutRamWrite], busy: Bool, idx: UInt, init: BigInt = 0): Valid[LutRamWrite] = {
    val o  = Wire(chiselTypeOf(w))
    val aw = w.bits.addr.getWidth
    o.valid     := busy || w.valid
    o.bits.addr := Mux(busy, idx.pad(aw)(aw - 1, 0), w.bits.addr)
    o.bits.data := Mux(busy, init.U, w.bits.data)
    o
  }
}

object MultiWriteRam {
  def apply(depth: Int, width: Int, raddr: Seq[UInt], writes: Seq[Valid[LutRamWrite]], clock: Clock): Seq[UInt] = {
    val copies = writes.map(w => LutRam(depth, width, raddr, w, clock))
    if (writes.size == 1) copies.head
    else {
      val last = RegInit(VecInit(Seq.fill(depth)(0.U(log2Ceil(writes.size).W))))
      val sel  = writes.map(w => Mux(w.valid, UIntToOH(w.bits.addr, depth), 0.U(depth.W)))
      for (a <- 0 until depth; (m, p) <- sel.zipWithIndex) when(m(a))(last(a) := p.U)
      raddr.indices.map { r =>
        val from = last(raddr(r))
        Mux1H(copies.zipWithIndex.map { case (d, p) => (from === p.U) -> d(r) })
      }
    }
  }
}

/** LUT RAM with several write ports without a table in flip-flops: one bank for each port, and the data is the XOR of the
  * banks at the address. A port writes its data XOR the other banks at its address (read in the same cycle), so the XOR
  * of all banks is its data after the write. Of two writes to one address in a cycle the later port counts (the earlier is
  * dropped). With `clear` valid, every bank writes 0 at its address (no other write may come then). For tables deeper than
  * the flip-flops of a live value table would be cheap (D-137).
  */
object XorRam {
  def apply(depth: Int, width: Int, raddr: Seq[UInt], writes: Seq[Valid[LutRamWrite]], clock: Clock,
      clear: Option[(Bool, UInt)] = None): Seq[UInt] = {
    val n  = writes.size
    val aw = log2Ceil(depth)
    val ww = writes.map(w => Wire(Valid(new LutRamWrite(depth, width))))
    // bank k reads `raddr`, then the address of every other port in order
    def pos(k: Int, b: Int): Int = raddr.size + (if (b < k) b else b - 1)
    val banks = (0 until n).map { k =>
      LutRam(depth, width, raddr ++ (0 until n).filter(_ != k).map(writes(_).bits.addr), ww(k), clock)
    }
    for (b <- 0 until n) {
      val later = (b + 1 until n).map(j => writes(j).valid && writes(j).bits.addr === writes(b).bits.addr)
      val others = (0 until n).filter(_ != b).map(k => banks(k)(pos(k, b))).foldLeft(0.U(width.W))(_ ^ _)
      ww(b).valid     := writes(b).valid && !later.foldLeft(false.B)(_ || _)
      ww(b).bits.addr := writes(b).bits.addr
      ww(b).bits.data := writes(b).bits.data ^ others
      clear.foreach { case (v, idx) =>
        when(v) {
          ww(b).valid     := true.B
          ww(b).bits.addr := idx.pad(aw)(aw - 1, 0)
          ww(b).bits.data := 0.U
        }
      }
    }
    raddr.indices.map(r => banks.map(_(r)).reduce(_ ^ _))
  }
}

/** Block RAM with one read port (the data of `raddr` in the next cycle) and one write port. Every entry starts as `init`. */
class SyncRam(depth: Int, width: Int, init: BigInt = 0) extends ExtModule {
  require(isPow2(depth) && depth >= 2 && init < (BigInt(1) << width))
  private val aw = log2Ceil(depth)
  override def desiredName = s"SyncRam_${depth}x${width}_i$init"
  val clock = IO(Input(Clock()))
  val raddr = IO(Input(UInt(aw.W)))
  val rdata = IO(Output(UInt(width.W)))
  val wen   = IO(Input(Bool()))
  val waddr = IO(Input(UInt(aw.W)))
  val wdata = IO(Input(UInt(width.W)))
  setInline(s"$desiredName.sv", s"""// src/main/scala/ooo/common/Ram.scala
    |module $desiredName(
    |  input  clock,
    |  input  [${aw - 1}:0] raddr,
    |  output reg [${width - 1}:0] rdata,
    |  input  wen,
    |  input  [${aw - 1}:0] waddr,
    |  input  [${width - 1}:0] wdata
    |);
    |  (* ram_style = "block" *) reg [${width - 1}:0] mem [0:${depth - 1}];
    |  initial for (int i = 0; i < $depth; i++) mem[i] = $width'd$init;
    |  always @(posedge clock) begin
    |    rdata <= mem[raddr];
    |    if (wen) mem[waddr] <= wdata;
    |  end
    |endmodule
    |""".stripMargin)
}

/** What [[LutRam]] reads at the addresses of the next cycle, from block RAM: each address is given a cycle early
  * (`nextAddr`, the value the read address has in the next cycle), and the data of a write in the cycle before the
  * read to that address is taken from a register instead of the RAM. Every read is the same as the LUT RAM's (D-139 area work).
  */
object EarlyRam {
  def apply(depth: Int, width: Int, nextAddr: Seq[UInt], write: Valid[LutRamWrite], clock: Clock, init: BigInt = 0): Seq[UInt] = {
    val aw = log2Ceil(depth)
    nextAddr.map { a0 =>
      val a = a0.pad(aw)(aw - 1, 0)
      val m = Module(new SyncRam(depth, width, init))
      m.clock := clock
      m.raddr := a
      m.wen   := write.valid
      m.waddr := write.bits.addr
      m.wdata := write.bits.data
      // compared in the cycle of the read, from registers: the early address is on the way from this cycle's answers
      val same = RegNext(write.valid, false.B) && RegNext(write.bits.addr) === RegNext(a)
      val data = RegNext(write.bits.data)
      Mux(same, data, m.rdata)
    }
  }
  /** `apply` at the addresses of the case that holds (one of `cases`): each case is read, and the registers of the
    * conditions choose after the RAM, so the conditions are not on the way to the RAM's address.
    */
  def choose(depth: Int, width: Int, cases: Seq[(Bool, Seq[UInt])], write: Valid[LutRamWrite], clock: Clock,
      init: BigInt = 0): Seq[UInt] = {
    assert(PopCount(cases.map(_._1)) === 1.U, "one case of an early read")
    val data = cases.map { case (_, a) => apply(depth, width, a, write, clock, init) }
    val sel  = cases.map { case (c, _) => RegNext(c, false.B) }
    data.head.indices.map(r => Mux1H(sel, data.map(_(r))))
  }
}

class LutRamWrite(depth: Int, width: Int) extends Bundle {
  val addr = UInt(log2Ceil(depth).W)
  val data = UInt(width.W)
}

/** One port of [[BlockRam]]: with `en`, writes the bytes in `mask` and reads the old data, which is there in the next cycle. */
class BlockRamPort(depth: Int, bytes: Int) extends Bundle {
  val en    = Input(Bool())
  val mask  = Input(UInt(bytes.W))
  val addr  = Input(UInt(log2Ceil(depth).W))
  val wdata = Input(UInt((8 * bytes).W))
  val rdata = Output(UInt((8 * bytes).W))
}

/** Block RAM with two ports and byte writes, read-first. Two writes of one byte in the same cycle are not allowed. */
class BlockRam(depth: Int, bytes: Int) extends ExtModule {
  require(isPow2(depth) && depth >= 2)
  private val (aw, w) = (log2Ceil(depth), 8 * bytes)
  override def desiredName = s"BlockRam_${depth}x$w"
  val clock = IO(Input(Clock()))
  val a     = IO(new BlockRamPort(depth, bytes))
  val b     = IO(new BlockRamPort(depth, bytes))
  private def ports(p: String) =
    s"""  input  ${p}_en,
       |  input  [${bytes - 1}:0] ${p}_mask,
       |  input  [${aw - 1}:0] ${p}_addr,
       |  input  [${w - 1}:0] ${p}_wdata,
       |  output reg [${w - 1}:0] ${p}_rdata""".stripMargin
  private def always(p: String) =
    s"""  always @(posedge clock) if (${p}_en) begin
       |    ${p}_rdata <= mem[${p}_addr];
       |    for (int i = 0; i < $bytes; i++) if (${p}_mask[i]) mem[${p}_addr][8 * i +: 8] <= ${p}_wdata[8 * i +: 8];
       |  end""".stripMargin
  setInline(s"$desiredName.sv",
    s"""// src/main/scala/ooo/common/Ram.scala
       |module $desiredName(
       |  input  clock,
       |${ports("a")},
       |${ports("b")}
       |);
       |  (* ram_style = "block" *) reg [${w - 1}:0] mem [0:${depth - 1}];
       |${always("a")}
       |${always("b")}
       |endmodule
       |""".stripMargin)
}
