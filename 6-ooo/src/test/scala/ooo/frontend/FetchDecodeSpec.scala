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

  // nop = addi x0,x0,0
  private val nop  = BigInt("00000013", 16)
  private val addi = BigInt("00100093", 16) // addi x1,x0,1
  private val jal  = BigInt("001000ef", 16) // jal x1, ...
  private val ret  = BigInt("00008067", 16) // jalr x0, x1, 0

  behavior of "Decode"

  it should "flag call and return heuristics" in {
    simulate(new Decode) { dut =>
      dut.io.in.valid.poke(true.B)
      dut.io.in.bits.pc.poke(0x1000.U)
      dut.io.in.bits.fault.poke(false.B)

      dut.io.in.bits.inst.poke(jal.U)
      dut.io.out.isJal.expect(true.B)
      dut.io.out.isCall.expect(true.B)
      dut.io.out.hasRd.expect(true.B)

      dut.io.in.bits.inst.poke(ret.U)
      dut.io.out.isJalr.expect(true.B)
      dut.io.out.isReturn.expect(true.B)
      dut.io.out.hasRd.expect(false.B)
    }
  }

  behavior of "Fetch + IdealIMem"

  it should "stream words and redirect" in {
    simulate(new Module {
      val io = IO(new Bundle {
        val active   = Input(Bool())
        val redirect = Input(new Redirect)
        val deq      = Decoupled(new FetchedInst)
      })
      val mem   = Module(new IdealIMem(Seq(addi, nop, nop, nop), 0x1000))
      val fetch = Module(new Fetch)
      fetch.io.imem     <> mem.io
      fetch.io.active   := io.active
      fetch.io.redirect := io.redirect
      io.deq <> fetch.io.deq
    }) { dut =>
      dut.io.active.poke(true.B)
      dut.io.redirect.valid.poke(false.B)
      dut.io.redirect.target.poke(0.U)
      dut.io.deq.ready.poke(true.B)

      var saw = Option.empty[BigInt]
      for (_ <- 0 until 8 if saw.isEmpty) {
        dut.clock.step(1)
        if (dut.io.deq.valid.peek().litToBoolean) {
          saw = Some(dut.io.deq.bits.inst.peek().litValue)
          dut.io.deq.bits.pc.expect(0x1000.U)
        }
      }
      assert(saw.contains(addi))

      // Redirect to third word (0x1008)
      dut.io.redirect.valid.poke(true.B)
      dut.io.redirect.target.poke(0x1008.U)
      dut.clock.step(1)
      dut.io.redirect.valid.poke(false.B)

      var saw2 = false
      for (_ <- 0 until 12 if !saw2) {
        dut.clock.step(1)
        if (dut.io.deq.valid.peek().litToBoolean &&
            dut.io.deq.bits.pc.peek().litValue == 0x1008) {
          saw2 = true
        }
      }
      assert(saw2)
    }
  }
}
