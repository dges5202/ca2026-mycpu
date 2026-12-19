// SPDX-License-Identifier: MIT
package ooo.frontend

import chisel3._
import chisel3.util._
import ooo.config.CoreConfig

class TageEntry(implicit c: CoreConfig) extends Bundle {
  val valid  = Bool()
  val useful = Bool()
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
    val gh        = Input(UInt(c.historyBits.W))
    val earlier   = Input(Vec(n, UInt(log2Ceil(n + 1).W))) // as `BpTables.io.earlier`
    val predTaken = Output(Vec(n, Bool()))
    val provider  = Output(Vec(n, UInt(2.W)))
    val upd       = Input(Valid(new BrResult)) // conditional branches only
  })

  val base = RegInit(VecInit(Seq.fill(c.tageBaseEntries)(2.U(2.W))))
  val tables = c.tageEntries.map(e => RegInit(VecInit(Seq.fill(e)(0.U.asTypeOf(new TageEntry)))))

  def baseIndex(pc: UInt): UInt = pc(log2Ceil(c.tageBaseEntries) + 1, 2)
  def index(t: Int, pc: UInt, gh: UInt): UInt = {
    val w = log2Ceil(c.tageEntries(t))
    pc(w + 1, 2) ^ Tage.fold(gh, c.tageHist(t), w)
  }
  def tag(t: Int, pc: UInt, gh: UInt): UInt = {
    val lo = log2Ceil(c.tageEntries(t)) + 2
    pc(lo + c.tageTagBits - 1, lo) ^ Tage.fold(gh, c.tageHist(t), c.tageTagBits)
  }

  for (i <- 0 until n) {
    var taken: Bool = base(baseIndex(io.lookupPc(i)))(1)
    var prov: UInt  = 0.U(2.W)
    val gh = if (c.ghPerSlot) (io.gh << io.earlier(i))(c.historyBits - 1, 0) else io.gh
    for (t <- 0 until nT) {
      val e   = tables(t)(index(t, io.lookupPc(i), gh))
      val hit = e.valid && e.tag === tag(t, io.lookupPc(i), gh)
      taken = Mux(hit, e.ctr(2), taken)
      prov = Mux(hit, (t + 1).U(2.W), prov)
    }
    io.predTaken(i) := taken
    io.provider(i)  := prov
  }

  // Every 2^18 cycles all useful bits are cleared, so that old entries can be replaced.
  val clr = RegInit(0.U(18.W))
  clr := clr + 1.U
  when(clr === 0.U) { tables.foreach(_.foreach(_.useful := false.B)) }

  val u    = io.upd.bits
  val prov = u.phtPrev
  def step(x: UInt, up: Bool): UInt =
    Mux(up, Mux(x.andR, x, x + 1.U), Mux(x === 0.U, x, x - 1.U))
  when(io.upd.valid) {
    val bi = baseIndex(u.pc)
    when(prov === 0.U) { base(bi) := step(base(bi), u.taken) }

    val idx = (0 until nT).map(t => index(t, u.pc, u.gh))
    val tg  = (0 until nT).map(t => tag(t, u.pc, u.gh))
    val ent = (0 until nT).map(t => tables(t)(idx(t)))
    var alt: Bool = base(bi)(1) // what the tables with shorter history say
    for (t <- 0 until nT) {
      when(prov === (t + 1).U) {
        tables(t)(idx(t)).ctr := step(ent(t).ctr, u.taken)
        when(ent(t).ctr(2) =/= alt) { tables(t)(idx(t)).useful := !u.misp }
      }
      alt = Mux(ent(t).valid && ent(t).tag === tg(t), ent(t).ctr(2), alt)
    }

    // After a mispredict one entry is allocated: the first free or not useful one with a longer history than the
    // provider's. If there is none, the first of them loses its useful bit.
    val longer = VecInit((0 until nT).map(t => prov < (t + 1).U))
    val free   = VecInit((0 until nT).map(t => longer(t) && (!ent(t).valid || !ent(t).useful)))
    for (t <- 0 until nT) {
      when(u.misp && free(t) && !free.take(t).foldLeft(false.B)(_ || _)) {
        val e = Wire(new TageEntry)
        e.valid  := true.B
        e.useful := false.B
        e.ctr    := Mux(u.taken, 4.U, 3.U)
        e.tag    := tg(t)
        tables(t)(idx(t)) := e
      }
      when(u.misp && !free.asUInt.orR && prov === t.U) { tables(t)(idx(t)).useful := false.B }
    }
  }
}

object Tage {
  /** The newest `len` history bits cut into pieces of `w` bits, xor-ed together. */
  def fold(gh: UInt, len: Int, w: Int): UInt =
    (0 until len by w).map(p => gh((p + w).min(len) - 1, p).pad(w)).reduce(_ ^ _)
}
