// SPDX-License-Identifier: MIT
package ooo.frontend

import chisel3._
import chisel3.util._
import ooo.common.{EarlyRam, LutRam, LutRamWrite, ResetSweep}
import ooo.config.CoreConfig

/** Shared BTB + gshare (or TAGE, `predictor`) state with `fetchWidth` combinatorial read ports. */
class BpTables(implicit c: CoreConfig) extends Module {
  val n = c.fetchWidth
  val useTage = c.predictor == "tage"
  require(useTage || (isPow2(c.phtEntries) && c.historyBits == c.phtIdxBits - 1))
  require(isPow2(c.btbEntries))

  val io = IO(new Bundle {
    val lookupPc  = Input(Vec(n, UInt(32.W)))
    val lookupEn  = Input(Vec(n, Bool()))
    val nextPcFire = Input(Vec(n, UInt(32.W))) // `lookupPc` in the next cycle with `lookupFire`
    val nextPcHold = Input(Vec(n, UInt(32.W))) // and without
    val lookupFire = Input(Bool())
    val slotPc     = Input(Vec(n, UInt(32.W))) // `lookupPc` in the next cycle without `lineKeep`
    val lineKeep   = Input(Bool())             // with it: `nextPcFire` or `nextPcHold`
    val ghSpecAny  = Input(Bool()) // `ghSpecValid` is `lookupFire && ghSpecAny`
    /** Conditional branches before this slot in the group (`ghPerSlot`; else 0): they shift its history as not taken. */
    val earlier   = Input(Vec(n, UInt(log2Ceil(n + 1).W)))
    val slotGh    = Output(Vec(n, UInt(c.historyBits.W))) // the history of each slot's lookup
    val hit       = Output(Vec(n, Bool()))
    val rawHit    = Output(Vec(n, Bool())) // `hit` without `lookupEn`
    val target    = Output(Vec(n, UInt(32.W)))
    val isCond    = Output(Vec(n, Bool()))
    val predTaken = Output(Vec(n, Bool())) // raw PHT MSB (ignore if !hit || !isCond)
    val phtPrev   = Output(Vec(n, UInt(2.W)))
    val phtIdx    = Output(Vec(n, UInt(c.phtIdxBits.W)))
    val ghOut     = Output(UInt(c.historyBits.W))
    val ghSpecValid = Input(Bool())
    val ghSpecNext  = Input(UInt(c.historyBits.W))
    val ghRestore   = Input(Valid(UInt(c.historyBits.W)))
    val upd       = Input(Vec(c.intIssueWidth, Valid(new BrResult)))
    val ready     = Output(Bool()) // the tables are set after reset
  })

  val gh  = RegInit(0.U(c.historyBits.W))
  val ghNext = Wire(UInt(c.historyBits.W)) // `gh` in the next cycle
  gh := ghNext

  def btbIndex(pc: UInt): UInt = pc(11, 2)
  def btbTag(pc: UInt): UInt   = pc(11 + c.btbTagBits, 12)

  io.ghOut := gh
  for (i <- 0 until n) io.slotGh(i) := (if (c.ghPerSlot) (gh << io.earlier(i))(c.historyBits - 1, 0) else gh)
  ghNext := Mux(io.ghRestore.valid, io.ghRestore.bits, Mux(io.ghSpecValid, io.ghSpecNext, gh))
  assert(io.ghSpecValid === (io.lookupFire && io.ghSpecAny))
  // `ghNext` with and without `lookupFire`
  val ghFire = Mux(io.ghRestore.valid, io.ghRestore.bits, Mux(io.ghSpecAny, io.ghSpecNext, gh))
  val ghHold = Mux(io.ghRestore.valid, io.ghRestore.bits, gh)

  // The tables are read in the cycle of the lookup, one write a cycle, set one entry a cycle after reset. The lookups read
  // block RAM a cycle early, from the next cycle's PC and history (`EarlyRam`), the same data as LUT RAM.
  private val (swp, swpIdx) = ResetSweep(if (useTage) c.btbEntries else c.btbEntries max c.phtEntries)
  val btbWr = Wire(Valid(new LutRamWrite(c.btbEntries, (new BtbEntry).getWidth)))
  btbWr.valid := false.B
  btbWr.bits  := DontCare
  val btbBits = (new BtbEntry).getWidth
  // the cases of the next cycle's PC
  val k = io.lineKeep
  val f = io.lookupFire
  def pcCases[T](g: Seq[UInt] => T): Seq[(Bool, T)] = Seq((k && f) -> g(io.nextPcFire), (k && !f) -> g(io.nextPcHold), (!k) -> g(io.slotPc))
  val btb  = EarlyRam.choose(c.btbEntries, btbBits, pcCases(_.map(btbIndex)), ResetSweep.write(btbWr, swp, swpIdx), clock)
  private val btbRef = LutRam(c.btbEntries, btbBits, io.lookupPc.map(btbIndex), ResetSweep.write(btbWr, swp, swpIdx), clock)
  for (i <- 0 until n) assert(swp || btb(i) === btbRef(i), "BTB block RAM")
  for (i <- 0 until n) {
    val pc  = io.lookupPc(i)
    val e   = btb(i).asTypeOf(new BtbEntry)
    val hit = e.valid && e.tag === btbTag(pc)
    io.hit(i)       := hit && io.lookupEn(i)
    io.rawHit(i)    := hit
    io.isCond(i)    := e.isCond
    io.target(i)    := Cat(pc(31, c.btbTargetBits + 2), e.target, 0.U(2.W)) // RSD ToRawAddrFromBTB_Addr
  }

  // Training from the int lanes' WB, as RSD `Gshare` / `BTB`: the first result of the cycle writes; one
  // of a later lane, when an earlier lane also wrote, waits in that lane's 32-entry queue (RSD has 2 lanes, so one queue),
  // which writes in a cycle with no direct write. Every branch and jump updates the PHT (its fetch-time counter +-1); only taken ones write
  // the BTB. Unlike RSD, a push to a full queue is dropped (RSD has no full check).
  val nU = c.intIssueWidth
  def sat(prev: UInt, taken: Bool): UInt =
    Mux(taken, Mux(prev === 3.U, 3.U, prev + 1.U), Mux(prev === 0.U, 0.U, prev - 1.U))
  def btbEntry(u: BrResult): BtbEntry = {
    val e = Wire(new BtbEntry)
    e.valid  := true.B
    e.tag    := btbTag(u.pc)
    e.target := u.target(c.btbTargetBits + 1, 2) // RSD ToBTB_Addr: bits [14:2]
    e.isCond := u.isCond
    e
  }
  def train[T <: Data](valid: Seq[Bool], data: Seq[T], write: T => Unit): Unit = {
    val direct = valid.reduce(_ || _)
    val queues = (1 until nU).map { k =>
      val q = Module(new Queue(chiselTypeOf(data.head), 32))
      q.io.enq.valid := valid(k) && valid.take(k).reduce(_ || _)
      q.io.enq.bits  := data(k)
      q
    }
    var taken: Bool = direct
    for (q <- queues) {
      q.io.deq.ready := !taken
      taken = taken || q.io.deq.valid
    }
    when(direct) {
      write(PriorityMux(valid, data))
    }
    queues.foreach(q => when(q.io.deq.fire)(write(q.io.deq.bits)))
  }
  if (useTage) {
    // `phtPrev` carries the provider's number. Conditional branches only; same one write a cycle as below.
    val tage = Module(new Tage)
    tage.io.lookupPc := io.lookupPc
    tage.io.nextPcFire := io.nextPcFire
    tage.io.nextPcHold := io.nextPcHold
    tage.io.lookupFire := io.lookupFire
    tage.io.slotPc     := io.slotPc
    tage.io.lineKeep   := io.lineKeep
    tage.io.gh       := gh
    tage.io.earlier  := io.earlier
    io.predTaken     := tage.io.predTaken
    io.phtPrev       := tage.io.provider
    io.phtIdx.foreach(_ := 0.U)
    io.ready := !swp && tage.io.ready
    tage.io.upd.valid := false.B
    tage.io.upd.bits  := io.upd(0).bits
    train(
      io.upd.map(u => u.valid && u.bits.isCond),
      io.upd.map(_.bits),
      (u: BrResult) => { tage.io.upd.valid := true.B; tage.io.upd.bits := u }
    )
  } else {
    val phtWr = Wire(Valid(new LutRamWrite(c.phtEntries, 2)))
    phtWr.valid := false.B
    phtWr.bits  := DontCare
    val idx = (0 until n).map(i => Gshare.index(io.lookupPc(i), io.slotGh(i), c.historyBits))
    val trainRead = if (c.phtTrainCurrent) Seq(phtWr.bits.addr) else Nil
    val phtWrS = ResetSweep.write(phtWr, swp, swpIdx, 2)
    // with a history for each slot the index needs this cycle's predictions: then LUT RAM
    val pht = if (c.ghPerSlot) LutRam(c.phtEntries, 2, idx ++ trainRead, phtWrS, clock, init = 2)
    else {
      def nextIdx(pcs: Seq[UInt], g: UInt) = pcs.map(p => Gshare.index(p, g, c.historyBits))
      val cases   = Seq((k && f) -> nextIdx(io.nextPcFire, ghFire), (k && !f) -> nextIdx(io.nextPcHold, ghHold),
        (!k && f) -> nextIdx(io.slotPc, ghFire), (!k && !f) -> nextIdx(io.slotPc, ghHold))
      val early   = EarlyRam.choose(c.phtEntries, 2, cases, phtWrS, clock, init = 2)
      val ref     = LutRam(c.phtEntries, 2, idx, phtWrS, clock, init = 2)
      for (i <- 0 until n) assert(swp || early(i) === ref(i), "PHT block RAM")
      early ++ (if (trainRead.isEmpty) Nil else LutRam(c.phtEntries, 2, trainRead, phtWrS, clock, init = 2))
    }
    io.ready := !swp
    for (i <- 0 until n) {
      io.predTaken(i) := pht(i)(1)
      io.phtPrev(i)   := pht(i)
      io.phtIdx(i)    := idx(i)
    }
    val phtW = io.upd.map { u =>
      val w = Wire(new PhtWrite)
      w.idx   := Gshare.index(u.bits.pc, u.bits.gh, c.historyBits)
      w.value := sat(u.bits.phtPrev, u.bits.taken)
      w.taken.foreach(_ := u.bits.taken)
      w
    }
    train(io.upd.map(_.valid), phtW, (w: PhtWrite) => {
      phtWr.valid     := true.B
      phtWr.bits.addr := w.idx
      phtWr.bits.data := w.taken.map(t => sat(pht(n), t)).getOrElse(w.value)
    })
  }
  val btbW = io.upd.map { u =>
    val w = Wire(new BtbWrite)
    w.idx   := btbIndex(u.bits.pc)
    w.entry := btbEntry(u.bits)
    w
  }
  train(io.upd.map(u => u.valid && u.bits.taken), btbW, (w: BtbWrite) => {
    btbWr.valid     := true.B
    btbWr.bits.addr := w.idx
    btbWr.bits.data := w.entry.asUInt
  })
}

/** A resolved branch or jump from an int lane's WB (RSD `BranchResult`). */
class BrResult(implicit c: CoreConfig) extends Bundle {
  val pc      = UInt(32.W)
  val target  = UInt(32.W) // taken target
  val taken   = Bool()
  val isCond  = Bool()
  val gh      = UInt(c.historyBits.W) // history at fetch
  val phtPrev = UInt(2.W) // gshare: the counter read at fetch; TAGE: the provider
  val misp    = Bool()
}

class PhtWrite(implicit c: CoreConfig) extends Bundle {
  val idx   = UInt(c.phtIdxBits.W)
  val value = UInt(2.W)
  val taken = if (c.phtTrainCurrent) Some(Bool()) else None
}

class BtbWrite(implicit c: CoreConfig) extends Bundle {
  val idx   = UInt(log2Ceil(c.btbEntries).W)
  val entry = new BtbEntry
}
