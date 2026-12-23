// SPDX-License-Identifier: MIT
package ooo.frontend

import chisel3._
import chisel3.simulator.scalatest.ChiselSim
import ooo.config.CoreConfig
import org.scalatest.flatspec.AnyFlatSpec

/** The same predictor written from its rules, one branch at a time, to check the RTL against. */
class TageModel(c: CoreConfig) {
  class E(var valid: Boolean = false, var useful: Boolean = false, var ctr: Int = 0, var tag: Int = 0)
  val nT     = c.tageEntries.size
  val base   = Array.fill(c.tageBaseEntries)(2)
  val tables = c.tageEntries.map(n => Array.fill(n)(new E))

  def fold(gh: BigInt, len: Int, w: Int): Int = {
    var x = 0
    for (b <- 0 until len) if (gh.testBit(b)) x ^= 1 << (b % w)
    x
  }
  def baseIdx(pc: Long): Int = ((pc >> 2) % c.tageBaseEntries).toInt
  def idx(t: Int, pc: Long, gh: BigInt): Int = {
    val n = c.tageEntries(t); val w = BigInt(n).bitLength - 1
    ((pc >> 2) % n).toInt ^ fold(gh, c.tageHist(t), w)
  }
  def tag(t: Int, pc: Long, gh: BigInt): Int =
    (((pc >> 2) / c.tageEntries(t)) % (1 << c.tageTagBits)).toInt ^ fold(gh, c.tageHist(t), c.tageTagBits)
  def entry(t: Int, pc: Long, gh: BigInt): E = tables(t)(idx(t, pc, gh))
  def hit(t: Int, pc: Long, gh: BigInt): Boolean = { val e = entry(t, pc, gh); e.valid && e.tag == tag(t, pc, gh) }

  /** (taken, provider), looking only at tables below `limit`. */
  def predict(pc: Long, gh: BigInt, limit: Int = nT): (Boolean, Int) =
    (limit - 1 to 0 by -1).find(hit(_, pc, gh)) match {
      case Some(t) => (entry(t, pc, gh).ctr >= 4, t + 1)
      case None    => (base(baseIdx(pc)) >= 2, 0)
    }

  def update(pc: Long, gh: BigInt, prov: Int, taken: Boolean, misp: Boolean): Unit = {
    def step(x: Int, max: Int) = if (taken) (x + 1).min(max) else (x - 1).max(0)
    val cand = (prov until nT).map(entry(_, pc, gh))
    val free = cand.indexWhere(e => !e.valid || !e.useful)
    if (prov == 0) base(baseIdx(pc)) = step(base(baseIdx(pc)), 3)
    else {
      val e = entry(prov - 1, pc, gh)
      if ((e.ctr >= 4) != predict(pc, gh, prov - 1)._1) e.useful = !misp
      e.ctr = step(e.ctr, 7)
    }
    if (misp && free >= 0) {
      val e = cand(free)
      e.valid = true; e.useful = false; e.ctr = if (taken) 4 else 3; e.tag = tag(prov + free, pc, gh)
    } else if (misp && cand.nonEmpty) cand.head.useful = false
  }
}

class TageSpec extends AnyFlatSpec with ChiselSim {
  behavior of "Tage"

  it should "keep to the storage of gshare" in {
    assert(CoreConfig.RsdMatched.directionBits == 4096)
    assert(CoreConfig.Tage.directionBits == 4096)
    assert(CoreConfig.TageTag8.directionBits == 4352)
  }

  for (cfg <- Seq(CoreConfig.Tage, CoreConfig.TageTag8))
    it should s"predict and learn as the software model (${cfg.name})" in {
      implicit val c: CoreConfig = cfg
      simulate(new Tage) { dut =>
        val r     = new scala.util.Random(1)
        val m     = new TageModel(c)
        // repeating outcomes first, so that the long histories come back; then noise, so that entries are fought over
        val pcs   = Seq.fill(12)(0x80000000L + 4 * r.nextInt(8192))
        val bias  = pcs.map(_ => r.nextInt(4))
        val seen  = Array.fill(4)(0)
        var gh    = BigInt(0)
        var wrong = 0
        var freeFails = 0
        def draw(n: Int) = {
          val k = if (r.nextInt(if (n < 8000) 400 else 20) == 0) r.nextInt(pcs.size) else n % pcs.size
          (k, Seq(pcs(k), pcs(r.nextInt(pcs.size))))
        }
        // the base table reads a cycle early: the next PCs go in before the clock edge, the PCs after it
        def early(look: Seq[Long]): Unit =
          for (v <- Seq(dut.io.nextPcFire, dut.io.nextPcHold, dut.io.slotPc); i <- 0 until 2) v(i).poke(look(i).U)
        var cur = draw(0)
        dut.io.lineKeep.poke(true.B); dut.io.lookupFire.poke(false.B); early(cur._2)
        for (i <- 0 until 2) dut.io.lookupPc(i).poke(cur._2(i).U)
        dut.reset.poke(true.B); dut.io.upd.valid.poke(false.B); dut.clock.step(); dut.reset.poke(false.B)
        while (!dut.io.ready.peek().litToBoolean) dut.clock.step() // the tables are set one entry a cycle
        for (n <- 0 until 12000) {
          val (k, look) = cur
          dut.io.gh.poke(gh.U)
          for (i <- 0 until 2) {
            dut.io.lookupPc(i).poke(look(i).U)
            val (t, p) = m.predict(look(i), gh)
            assert(dut.io.predTaken(i).peek().litToBoolean == t, s"direction at step $n")
            assert(dut.io.provider(i).peek().litValue == p, s"provider at step $n")
          }
          val (pred, prov) = m.predict(pcs(k), gh)
          val taken = bias(k) match {
            case 0 => gh.testBit(2)
            case 1 => gh.testBit(11) ^ gh.testBit(1)
            case 2 => gh.testBit(30)
            case _ => if (n < 8000) (n / pcs.size) % 5 != 0 else r.nextInt(8) != 0
          }
          seen(prov) += 1
          if (pred != taken) {
            wrong += 1
            if (prov < 3 && (prov until 3).forall { t => val e = m.entry(t, pcs(k), gh); e.valid && e.useful }) freeFails += 1
          }
          val u = dut.io.upd
          u.valid.poke(true.B)
          u.bits.pc.poke(pcs(k).U); u.bits.gh.poke(gh.U); u.bits.phtPrev.poke(prov.U)
          u.bits.taken.poke(taken.B); u.bits.misp.poke((pred != taken).B)
          u.bits.isCond.poke(true.B); u.bits.target.poke(0.U)
          m.update(pcs(k), gh, prov, taken, pred != taken)
          if (n + 1 < 12000) { cur = draw(n + 1); early(cur._2) }
          dut.clock.step()
          gh = ((gh << 1) | (if (taken) 1 else 0)) & ((BigInt(1) << c.historyBits) - 1)
        }
        info(s"providers ${seen.mkString(" ")}, wrong $wrong, no free entry $freeFails")
        assert(seen.forall(_ > 100) && freeFails > 0) // every table and the replacement rule were used
      }
    }
}
