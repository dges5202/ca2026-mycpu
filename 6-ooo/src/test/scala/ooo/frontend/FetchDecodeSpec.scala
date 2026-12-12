// SPDX-License-Identifier: MIT
package ooo.frontend

import chisel3._
import chisel3.util._
import chisel3.simulator.scalatest.ChiselSim
import ooo.common.{CommitRecord, FetchedInst, MicroOp, RasSnapshot, Redirect, UndoRecord}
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

  it should "classify ecall/mret/csr and set exception cause (D-075)" in {
    simulate(new Decode) { dut =>
      dut.io.in.valid.poke(true.B)
      dut.io.in.bits.pc.poke(0x1000.U)
      dut.io.in.bits.fault.poke(false.B)

      dut.io.in.bits.inst.poke("h00000073".U) // ecall
      dut.io.out.exception.expect(true.B)
      dut.io.out.cause.expect(11.U)
      dut.io.out.serialize.expect(true.B)
      dut.io.out.isCsr.expect(false.B)

      dut.io.in.bits.inst.poke("h30200073".U) // mret
      dut.io.out.isMret.expect(true.B)
      dut.io.out.exception.expect(false.B)
      dut.io.out.serialize.expect(true.B)

      dut.io.in.bits.inst.poke("h301020f3".U) // csrrs x1, misa, x0
      dut.io.out.isCsr.expect(true.B)
      dut.io.out.hasRd.expect(true.B)
      dut.io.out.serialize.expect(true.B)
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

  behavior of "Frontend dual-slot RAS (D-073)"

  it should "push RAS for a call in slot 1 so a later return redirects correctly" in {
    // Line 0x1000: addi (slot0) + jal ra, +16 (slot1 @0x1004) → push 0x1008, redirect to 0x1014
    // 0x1014: ret → DecodeRedirect must target 0x1008 (fails if only slot0 updates RAS)
    val words = Seq(
      BigInt("00000013", 16), // 0x1000 addi/nop
      BigInt("010000ef", 16), // 0x1004 jal ra, +16 → 0x1014
      BigInt("00000013", 16), // 0x1008
      BigInt("00000013", 16), // 0x100c
      BigInt("00000013", 16), // 0x1010
      BigInt("00008067", 16), // 0x1014 ret
      BigInt("00000013", 16),
      BigInt("00000013", 16)
    )

    simulate(new Module {
      val io = IO(new Bundle {
        val active         = Input(Bool())
        val stall          = Input(Bool())
        val redirect       = Input(new Redirect)
        val decodeRedirect = Output(new Redirect)
        val out            = Output(Vec(c.renameWidth, new MicroOp))
      })
      val mem = Module(new IdealICache(words, 0x1000))
      val fe  = Module(new Frontend)
      fe.io.imem <> mem.io
      fe.io.active   := io.active
      fe.io.stall    := io.stall
      fe.io.redirect := io.redirect
      fe.io.undo.foreach(_ := 0.U.asTypeOf(new UndoRecord))
      fe.io.commit.foreach { cm =>
        cm.valid := false.B
        cm.bits  := 0.U.asTypeOf(new CommitRecord)
      }
      fe.io.bpUpdValid   := false.B
      fe.io.bpUpdPc      := 0.U
      fe.io.bpUpdTarget  := 0.U
      fe.io.bpUpdTaken   := false.B
      fe.io.bpUpdIsCond  := false.B
      fe.io.bpUpdPhtIdx  := 0.U
      fe.io.bpUpdPhtPrev := 0.U
      fe.io.ghRestore.valid := false.B
      fe.io.ghRestore.bits  := 0.U
      fe.io.rasRestore.valid := false.B
      fe.io.rasRestore.bits  := 0.U.asTypeOf(new RasSnapshot)
      io.decodeRedirect := fe.io.decodeRedirect
      io.out            := fe.io.out
    }) { dut =>
      dut.io.active.poke(true.B)
      dut.io.stall.poke(false.B)
      dut.io.redirect.valid.poke(false.B)
      dut.io.redirect.target.poke(0.U)

      var sawRetRedirect = false
      for (_ <- 0 until 40 if !sawRetRedirect) {
        dut.clock.step(1)
        if (dut.io.decodeRedirect.valid.peek().litToBoolean &&
            dut.io.decodeRedirect.target.peek().litValue == 0x1008) {
          sawRetRedirect = true
        }
      }
      assert(sawRetRedirect, "return at 0x1014 must DecodeRedirect to RAS return addr 0x1008")
    }
  }
}
