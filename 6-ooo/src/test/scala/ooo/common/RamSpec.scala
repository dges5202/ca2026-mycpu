// SPDX-License-Identifier: MIT
package ooo.common

import chisel3._
import chisel3.simulator.scalatest.ChiselSim
import chisel3.util._
import org.scalatest.flatspec.AnyFlatSpec

class LutRamHarness extends Module {
  val io = IO(new Bundle {
    val raddr = Input(Vec(2, UInt(4.W)))
    val rdata = Output(Vec(2, UInt(5.W)))
    val write = Input(Valid(new LutRamWrite(16, 5)))
  })
  LutRam(16, 5, io.raddr, io.write, clock, init = 9).zip(io.rdata).foreach { case (d, o) => o := d }
}

class MultiWriteRamHarness extends Module {
  val io = IO(new Bundle {
    val raddr = Input(Vec(2, UInt(4.W)))
    val rdata = Output(Vec(2, UInt(5.W)))
    val write = Input(Vec(3, Valid(new LutRamWrite(16, 5))))
  })
  MultiWriteRam(16, 5, io.raddr, io.write, clock).zip(io.rdata).foreach { case (d, o) => o := d }
}

class BlockRamHarness extends Module {
  val a = IO(new BlockRamPort(16, 4))
  val b = IO(new BlockRamPort(16, 4))
  val m = Module(new BlockRam(16, 4))
  m.clock := clock
  m.a <> a
  m.b <> b
}

class RamSpec extends AnyFlatSpec with ChiselSim {
  "LutRam" should "start with its initial value, read at once and write at the clock edge" in {
    simulate(new LutRamHarness) { dut =>
      val rnd   = new scala.util.Random(1)
      val model = Array.fill(16)(9)
      for (_ <- 0 until 300) {
        val (r, w, d, en) = (Seq.fill(2)(rnd.nextInt(16)), rnd.nextInt(16), rnd.nextInt(32), rnd.nextBoolean())
        r.zipWithIndex.foreach { case (x, i) => dut.io.raddr(i).poke(x.U) }
        dut.io.write.valid.poke(en.B); dut.io.write.bits.addr.poke(w.U); dut.io.write.bits.data.poke(d.U)
        r.zipWithIndex.foreach { case (x, i) => dut.io.rdata(i).expect(model(x).U) }
        dut.clock.step()
        if (en) model(w) = d
      }
    }
  }

  "MultiWriteRam" should "read the last write to an address, whichever port wrote it" in {
    simulate(new MultiWriteRamHarness) { dut =>
      val rnd   = new scala.util.Random(3)
      val model = Array.fill(16)(0)
      dut.io.write.foreach(_.valid.poke(false.B))
      dut.reset.poke(true.B); dut.clock.step(); dut.reset.poke(false.B)
      for (_ <- 0 until 600) {
        val r = Seq.fill(2)(rnd.nextInt(16))
        val w = Seq.fill(3)((rnd.nextBoolean(), rnd.nextInt(16), rnd.nextInt(32)))
        r.zipWithIndex.foreach { case (x, i) => dut.io.raddr(i).poke(x.U) }
        w.zip(dut.io.write).foreach { case ((en, a, d), p) => p.valid.poke(en.B); p.bits.addr.poke(a.U); p.bits.data.poke(d.U) }
        r.zipWithIndex.foreach { case (x, i) => dut.io.rdata(i).expect(model(x).U) }
        dut.clock.step()
        w.foreach { case (en, a, d) => if (en) model(a) = d }
      }
    }
  }

  "BlockRam" should "read the old data in the next cycle on both ports, write the masked bytes, and hold without en" in {
    simulate(new BlockRamHarness) { dut =>
      val rnd   = new scala.util.Random(2)
      val model = Array.fill(16)(BigInt(0))
      val ports = Seq(dut.a, dut.b)
      for (x <- 0 until 16) { // known contents
        dut.a.en.poke(true.B); dut.b.en.poke(false.B); dut.a.mask.poke(15.U); dut.a.addr.poke(x.U); dut.a.wdata.poke(0.U)
        dut.clock.step()
      }
      val out = Array(BigInt(0), BigInt(0))
      for (n <- 0 until 400) {
        val ops = Seq.fill(2)((n == 0 || rnd.nextInt(4) > 0, if (rnd.nextBoolean()) rnd.nextInt(16) else 0, rnd.nextInt(16), BigInt(32, rnd)))
        val bad = ops(0)._1 && ops(1)._1 && ops(0)._3 == ops(1)._3 && (ops(0)._2 & ops(1)._2) != 0 // both write a byte
        val use = if (bad) Seq(ops(0), ops(1).copy(_2 = 0)) else ops
        ports.zip(use).foreach { case (p, (en, mask, addr, data)) =>
          p.en.poke(en.B); p.mask.poke(mask.U); p.addr.poke(addr.U); p.wdata.poke(data.U)
        }
        dut.clock.step()
        val old = model.clone()
        use.zipWithIndex.foreach { case ((en, mask, addr, data), i) =>
          if (en) {
            out(i) = old(addr)
            for (b <- 0 until 4 if ((mask >> b) & 1) == 1) {
              val m = BigInt(0xff) << (8 * b)
              model(addr) = (model(addr) & ~m) | (data & m)
            }
          }
          ports(i).rdata.expect(out(i).U)
        }
      }
    }
  }
}
