// SPDX-License-Identifier: MIT
package ooo.frontend

import chisel3._
import chisel3.util._
import ooo.common.{EarlyRam, LutRam, LutRamWrite, ResetSweep}
import ooo.config.CoreConfig

class TageEntry(implicit c: CoreConfig) extends Bundle {
  val valid  = Bool()
  val ctr    = UInt(3.W)
  val tag    = UInt(c.tageTagBits.W)
}

/** TAGE direction predictor: the rules of the version tried on RSD (D-048, `comparison/rsd-patches/experiments/Tage.sv`).
  *
  * The prediction comes from the provider: the tagged table with the longest history whose tag matches, else the base table
  * (number 0). Each branch carries its provider's number and its fetch-time history to the update.
  */
class Tage(implicit c: CoreConfig) extends Module {
  val n  = c.fetchWidth
  val nT = c.tageEntries.size

  val io = IO(new Bundle {
    val lookupPc  = Input(Vec(n, UInt(32.W)))
    val nextPcFire = Input(Vec(n, UInt(32.W))) // as `BpTables.io.nextPcFire`
    val nextPcHold = Input(Vec(n, UInt(32.W)))
    val lookupFire = Input(Bool())
    val slotPc     = Input(Vec(n, UInt(32.W)))
    val lineKeep   = Input(Bool())
    val gh        = Input(UInt(c.historyBits.W))
    val earlier   = Input(Vec(n, UInt(log2Ceil(n + 1).W))) // as `BpTables.io.earlier`
    val predTaken = Output(Vec(n, Bool()))
    val provider  = Output(Vec(n, UInt(2.W)))
    val upd       = Input(Valid(new BrResult)) // conditional branches only
    val ready     = Output(Bool())             // the tables are set after reset
  })
  private val (swp, swpIdx) = ResetSweep((c.tageBaseEntries +: c.tageEntries).max)
  io.ready := !swp

  // The tables are LUT RAM; only the useful bits are registers, as all of them are cleared at once.
  val useful = c.tageEntries.map(e => RegInit(VecInit(Seq.fill(e)(false.B))))

  def baseIndex(pc: UInt): UInt = pc(log2Ceil(c.tageBaseEntries) + 1, 2)
  def index(t: Int, pc: UInt, gh: UInt): UInt = {
    val w = log2Ceil(c.tageEntries(t))
    pc(w + 1, 2) ^ Tage.fold(gh, c.tageHist(t), w)
  }
  def tag(t: Int, pc: UInt, gh: UInt): UInt = {
    val lo = log2Ceil(c.tageEntries(t)) + 2
    pc(lo + c.tageTagBits - 1, lo) ^ Tage.fold(gh, c.tageHist(t), c.tageTagBits)
  }

  // Read port i < n: the lookup of slot i. Port n: the entry that is updated.
  val u      = io.upd.bits
  val slotGh = (0 until n).map(i => if (c.ghPerSlot) (io.gh << io.earlier(i))(c.historyBits - 1, 0) else io.gh)
  val pcs    = io.lookupPc :+ u.pc
  val baseWr = Wire(Valid(new LutRamWrite(c.tageBaseEntries, 2)))
  // the lookups of the base table read block RAM a cycle early (`EarlyRam`); the update reads LUT RAM
  val baseWrS = ResetSweep.write(baseWr, swp, swpIdx, 2)
  val base   = EarlyRam.choose(c.tageBaseEntries, 2, Seq(
    (io.lineKeep && io.lookupFire) -> io.nextPcFire.map(baseIndex), (io.lineKeep && !io.lookupFire) -> io.nextPcHold.map(baseIndex),
    (!io.lineKeep) -> io.slotPc.map(baseIndex)), baseWrS, clock, init = 2) ++
    LutRam(c.tageBaseEntries, 2, Seq(baseIndex(u.pc)), baseWrS, clock, init = 2)
  private val baseRef = LutRam(c.tageBaseEntries, 2, io.lookupPc.map(baseIndex), baseWrS, clock, init = 2)
  for (i <- 0 until n) assert(swp || base(i) === baseRef(i), "TAGE base block RAM")
  val tabWr  = c.tageEntries.map(e => Wire(Valid(new LutRamWrite(e, (new TageEntry).getWidth))))
  // With a history for each slot, slot i reads the tables once for each number of earlier branches (0 to i), and the
  // BTB's answer only chooses among the predictions: it is not before the table reads.
  val opts: Seq[Seq[UInt]] = (0 until n).map(i =>
    if (c.ghPerSlot && i > 0) (0 to i).map(e => (io.gh << e)(c.historyBits - 1, 0)) else Seq(slotGh(i)))
  val ports  = (0 until n).flatMap(i => opts(i).map(g => (i, g)))
  val tables = (0 until nT).map { t =>
    val addr = ports.map { case (i, g) => index(t, io.lookupPc(i), g) } :+ index(t, u.pc, u.gh)
    LutRam(c.tageEntries(t), (new TageEntry).getWidth, addr, ResetSweep.write(tabWr(t), swp, swpIdx), clock)
      .map(_.asTypeOf(new TageEntry))
  }
  // the update read is the last port
  def upd(t: Int): TageEntry = tables(t)(ports.length)

  for (i <- 0 until n) {
    val first = ports.indexWhere(_._1 == i)
    val pred = opts(i).zipWithIndex.map { case (g, e) =>
      var taken: Bool = base(i)(1)
      var prov: UInt  = 0.U(2.W)
      for (t <- 0 until nT) {
        val en  = tables(t)(first + e)
        val hit = en.valid && en.tag === tag(t, io.lookupPc(i), g)
        taken = Mux(hit, en.ctr(2), taken)
        prov = Mux(hit, (t + 1).U(2.W), prov)
      }
      (taken, prov)
    }
    if (pred.length == 1) {
      io.predTaken(i) := pred.head._1
      io.provider(i)  := pred.head._2
    } else {
      io.predTaken(i) := MuxLookup(io.earlier(i), pred.head._1)((1 until pred.length).map(e => e.U -> pred(e)._1))
      io.provider(i)  := MuxLookup(io.earlier(i), pred.head._2)((1 until pred.length).map(e => e.U -> pred(e)._2))
    }
  }

  // Every 2^18 cycles all useful bits are cleared, so that old entries can be replaced.
  val clr = RegInit(0.U(18.W))
  clr := clr + 1.U
  when(clr === 0.U) { useful.foreach(_.foreach(_ := false.B)) }

  val prov = u.phtPrev
  def step(x: UInt, up: Bool): UInt =
    Mux(up, Mux(x.andR, x, x + 1.U), Mux(x === 0.U, x, x - 1.U))
  baseWr.valid     := io.upd.valid && prov === 0.U
  baseWr.bits.addr := baseIndex(u.pc)
  baseWr.bits.data := step(base(n), u.taken)
  // A table is written by its provider's new counter or by an allocation, never both: that goes to a longer history.
  val newEnt = (0 until nT).map(t => WireDefault(upd(t)))
  for (t <- 0 until nT) {
    tabWr(t).valid     := false.B
    tabWr(t).bits.addr := index(t, u.pc, u.gh)
    tabWr(t).bits.data := newEnt(t).asUInt
  }
  when(io.upd.valid) {

    val idx = (0 until nT).map(t => index(t, u.pc, u.gh))
    val tg  = (0 until nT).map(t => tag(t, u.pc, u.gh))
    val ent = (0 until nT).map(upd)
    val use = (0 until nT).map(t => useful(t)(idx(t)))
    var alt: Bool = base(n)(1) // what the tables with shorter history say
    for (t <- 0 until nT) {
      when(prov === (t + 1).U) {
        tabWr(t).valid := true.B
        newEnt(t).ctr  := step(ent(t).ctr, u.taken)
        when(ent(t).ctr(2) =/= alt) { useful(t)(idx(t)) := !u.misp }
      }
      alt = Mux(ent(t).valid && ent(t).tag === tg(t), ent(t).ctr(2), alt)
    }

    // After a mispredict one entry is allocated: the first free or not useful one with a longer history than the
    // provider's. If there is none, the first of them loses its useful bit.
    val longer = VecInit((0 until nT).map(t => prov < (t + 1).U))
    val free   = VecInit((0 until nT).map(t => longer(t) && (!ent(t).valid || !use(t))))
    for (t <- 0 until nT) {
      when(u.misp && free(t) && !free.take(t).foldLeft(false.B)(_ || _)) {
        tabWr(t).valid    := true.B
        newEnt(t).valid   := true.B
        newEnt(t).ctr     := Mux(u.taken, 4.U, 3.U)
        newEnt(t).tag     := tg(t)
        useful(t)(idx(t)) := false.B
      }
      when(u.misp && !free.asUInt.orR && prov === t.U) { useful(t)(idx(t)) := false.B }
    }
  }
}

object Tage {
  /** The newest `len` history bits cut into pieces of `w` bits, xor-ed together. */
  def fold(gh: UInt, len: Int, w: Int): UInt =
    (0 until len by w).map(p => gh((p + w).min(len) - 1, p).pad(w)).reduce(_ ^ _)
}
