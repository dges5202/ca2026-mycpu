// SPDX-License-Identifier: MIT
package ooo.frontend

import chisel3._
import chisel3.util._
import chisel3.simulator.scalatest.ChiselSim
import ooo.common.{FetchedInst, Redirect}
import ooo.config.CoreConfig
import org.scalatest.flatspec.AnyFlatSpec

class FetchDecodeSpec extends AnyFlatSpec with ChiselSim {
  implicit val c: CoreConfig = CoreConfig.RsdMatched.copy(resetPc = 0x1000)

  private val nop  = BigInt("00000013", 16)
  private val addi = BigInt("00100093", 16)
  private val jal  = BigInt("001000ef", 16)
  private val ret  = BigInt("00008067", 16)

  behavior of "Decode"

  it should "flag call and return heuristics" in {
    simulate(new Decode) { dut =>
      dut.io.in.valid.poke(true.B)
      dut.io.in.bits.pc.poke(0x1000.U)
      dut.io.in.bits.fault.poke(false.B)

      dut.io.in.bits.inst.poke(jal.U)
      dut.io.out.isJal.expect(true.B)
      dut.io.out.isCall.expect(true.B)

      dut.io.in.bits.inst.poke(ret.U)
      dut.io.out.isJalr.expect(true.B)
      dut.io.out.isReturn.expect(true.B)
    }
  }

  behavior of "Fetch + IdealICache width-2"

  it should "pack two words from one line and redirect" in {
    simulate(new Module {
      val io = IO(new Bundle {
        val active   = Input(Bool())
        val redirect = Input(new Redirect)
        val deq      = Decoupled(Vec(c.fetchWidth, Valid(new FetchedInst)))
      })
      val mem   = Module(new IdealICache(Seq(addi, nop, nop, nop), 0x1000))
      val fetch = Module(new Fetch)
      fetch.io.imem     <> mem.io
      fetch.io.active   := io.active
      fetch.io.redirect := io.redirect
      fetch.io.predTaken.foreach(_ := false.B)
      fetch.io.predTarget.foreach(_ := 0.U)
      io.deq <> fetch.io.deq
    }) { dut =>
      dut.io.active.poke(true.B)
      dut.io.redirect.valid.poke(false.B)
      dut.io.redirect.target.poke(0.U)
      dut.io.deq.ready.poke(true.B)

      var got = false
      for (_ <- 0 until 10 if !got) {
        dut.clock.step(1)
        if (dut.io.deq.valid.peek().litToBoolean) {
          dut.io.deq.bits(0).valid.expect(true.B)
          dut.io.deq.bits(0).bits.inst.expect(addi.U)
          dut.io.deq.bits(0).bits.pc.expect(0x1000.U)
          dut.io.deq.bits(1).valid.expect(true.B)
          dut.io.deq.bits(1).bits.inst.expect(nop.U)
          dut.io.deq.bits(1).bits.pc.expect(0x1004.U)
          got = true
        }
      }
      assert(got)

      dut.io.redirect.valid.poke(true.B)
      dut.io.redirect.target.poke(0x1008.U)
      dut.clock.step(1)
      dut.io.redirect.valid.poke(false.B)

      var got2 = false
      for (_ <- 0 until 12 if !got2) {
        dut.clock.step(1)
        if (dut.io.deq.valid.peek().litToBoolean &&
            dut.io.deq.bits(0).bits.pc.peek().litValue == 0x1008) {
          got2 = true
        }
      }
      assert(got2)
    }
  }
}
