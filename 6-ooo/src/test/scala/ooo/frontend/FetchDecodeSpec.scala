// SPDX-License-Identifier: MIT
package ooo.frontend

import chisel3._
import chisel3.util._
import chisel3.simulator.scalatest.ChiselSim
import ooo.common.{CommitRecord, FetchedInst, MicroOp, RasSnapshot, Redirect, UndoRecord}
import ooo.config.CoreConfig
import org.scalatest.flatspec.AnyFlatSpec

class FetchDecodeSpec extends AnyFlatSpec with ChiselSim {
  implicit val c: CoreConfig = ooo.TestConfig.base.copy(resetPc = 0x1000)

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
      mem.init.valid := false.B
      mem.init.bits  := DontCare
      val fetch = Module(new Fetch)
      fetch.io.imem     <> mem.io
      fetch.io.active   := io.active
      fetch.io.redirect := io.redirect
      fetch.io.serialNext := false.B
      fetch.io.predTaken.foreach(_ := false.B)
      fetch.io.predTakenRaw.foreach(_ := false.B)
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

      // The request for the target goes out in the redirect cycle (RSD NextPCStage).
      dut.io.deq.valid.expect(true.B)
      dut.io.deq.bits(0).bits.pc.expect(0x1008.U)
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
        val ready          = Output(Bool())
      })
      val mem = Module(new IdealICache(words, 0x1000))
      mem.init.valid := false.B
      mem.init.bits  := DontCare
      val fe  = Module(new Frontend)
      fe.io.imem <> mem.io
      fe.io.active   := io.active
      fe.io.stall    := io.stall
      fe.io.redirect := io.redirect
      fe.io.serialNext := false.B
    fe.io.serialNext := false.B
      fe.io.undo.foreach(_ := 0.U.asTypeOf(new UndoRecord))
      fe.io.commit.foreach { cm =>
        cm.valid := false.B
        cm.bits  := 0.U.asTypeOf(new CommitRecord)
      }
      fe.io.bpUpd.foreach { u =>
        u.valid := false.B
        u.bits  := 0.U.asTypeOf(new BrResult)
      }
      fe.io.ghRestore.valid := false.B
      fe.io.ghRestore.bits  := 0.U
      fe.io.ghRestoreShift := false.B
      fe.io.rasRestore.valid := false.B
      fe.io.rasRestore.bits  := 0.U.asTypeOf(new RasSnapshot)
      io.decodeRedirect := fe.io.decodeRedirect
      io.out            := fe.io.out
      io.ready          := fe.io.bpReady
    }) { dut =>
      dut.io.active.poke(true.B)
      dut.io.stall.poke(false.B)
      dut.io.redirect.valid.poke(false.B)
      dut.io.redirect.target.poke(0.U)
      while (!dut.io.ready.peek().litToBoolean) dut.clock.step()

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

  behavior of "Frontend stages (ADR-0008)"

  private class Bench(words: Seq[BigInt]) extends Module {
    val io = IO(new Bundle {
      val stall    = Input(Bool())
      val redirect = Input(new Redirect)
      val train    = Input(Bool()) // BTB and PHT: conditional branch at 0x1000, taken to 0x1000
      val out      = Output(Vec(c.renameWidth, new MicroOp))
      val outRas   = Output(Vec(c.renameWidth, new RasSnapshot))
      val ready    = Output(Bool())
    })
    val mem = Module(new IdealICache(words, 0x1000))
    mem.init.valid := false.B
    mem.init.bits  := DontCare
    val fe  = Module(new Frontend)
    fe.io.imem <> mem.io
    io.outRas      := fe.io.outRas
    io.ready       := fe.io.bpReady
    fe.io.active   := !io.train
    fe.io.stall    := io.stall
    fe.io.redirect := io.redirect
    fe.io.serialNext := false.B
    fe.io.undo.foreach(_ := 0.U.asTypeOf(new UndoRecord))
    // Commit in the cycle after rename, so that the free list never runs empty.
    for (i <- 0 until c.commitWidth) {
      val r = Wire(new CommitRecord)
      r := 0.U.asTypeOf(new CommitRecord)
      r.lrd       := fe.io.out(i).lrd
      r.prd       := fe.io.out(i).prd
      r.stalePrd  := fe.io.out(i).stalePrd
      r.freeStale := fe.io.out(i).hasRd
      fe.io.commit(i).valid := RegNext(fe.io.out(i).valid, false.B)
      fe.io.commit(i).bits  := RegNext(r)
    }
    fe.io.bpUpd.foreach { u =>
      u.valid := false.B
      u.bits  := 0.U.asTypeOf(new BrResult)
    }
    fe.io.bpUpd(0).valid        := io.train
    fe.io.bpUpd(0).bits.pc      := 0x1000.U
    fe.io.bpUpd(0).bits.target  := 0x1000.U
    fe.io.bpUpd(0).bits.taken   := true.B
    fe.io.bpUpd(0).bits.isCond  := true.B
    fe.io.bpUpd(0).bits.phtPrev := 2.U
    fe.io.ghRestore.valid  := false.B
    fe.io.ghRestore.bits   := 0.U
    fe.io.ghRestoreShift  := false.B
    fe.io.rasRestore.valid := false.B
    fe.io.rasRestore.bits  := 0.U.asTypeOf(new RasSnapshot)
    io.out := fe.io.out
  }

  /** PCs that leave rename, with the cycle they leave in. */
  private def follow(dut: Bench, n: Int, stall: Int => Boolean): Seq[(Long, Int)] = {
    val got = scala.collection.mutable.ArrayBuffer.empty[(Long, Int)]
    var cyc = 0
    while (got.size < n && cyc < 60 * n) {
      dut.io.stall.poke(stall(cyc).B)
      for (o <- dut.io.out if o.valid.peek().litToBoolean) got += ((o.pc.peek().litValue.toLong, cyc))
      dut.clock.step()
      cyc += 1
    }
    got.take(n).toSeq
  }

  private def start(dut: Bench): Unit = {
    dut.io.stall.poke(false.B)
    dut.io.redirect.valid.poke(false.B)
    dut.io.redirect.target.poke(0.U)
    dut.io.train.poke(false.B)
    while (!dut.io.ready.peek().litToBoolean) dut.clock.step() // the predictor sets its tables after reset
  }

  // A loop through jal, a call and two returns.
  private val callLoop = Seq(
    BigInt("010000ef", 16), // 0x1000 jal ra, 0x1010
    BigInt("ffdff06f", 16), // 0x1004 jal x0, 0x1000
    nop, nop,
    addi,                   // 0x1010
    ret,                    // 0x1014
    nop, nop
  )
  private val callLoopPcs = Seq(0x1000L, 0x1010L, 0x1014L, 0x1004L)

  it should "follow the same path under random stalls, with corrections waiting in rename" in {
    val rnd = new scala.util.Random(7)
    simulate(new Bench(callLoop)) { dut =>
      start(dut)
      val got = follow(dut, 200, _ => rnd.nextInt(3) == 0).map(_._1)
      assert(got == Seq.tabulate(200)(i => callLoopPcs(i % 4)))
    }
  }

  it should "lose 3 cycles on a decode correction, as RSD's stages do" in {
    simulate(new Bench(callLoop)) { dut =>
      start(dut)
      val got = follow(dut, 40, _ => false).drop(8)
      // jal -> its target, and ret -> its target: ID, then RN + NP, IF, PD, ID.
      val gaps = got.zip(got.tail).collect { case ((a, ca), (_, cb)) if a != 0x1010 => cb - ca }
      assert(gaps.forall(_ == 4), gaps)
    }
  }

  it should "put the target of a redirect into rename 4 cycles later, whatever it was doing" in {
    val rnd = new scala.util.Random(11)
    simulate(new Bench(callLoop)) { dut =>
      start(dut)
      for (_ <- 0 until 40) {
        follow(dut, 1 + rnd.nextInt(6), _ => rnd.nextInt(3) == 0)
        dut.io.stall.poke(rnd.nextBoolean().B)
        dut.io.redirect.valid.poke(true.B)
        dut.io.redirect.target.poke(0x1010.U)
        assert(!dut.io.out.exists(_.valid.peek().litToBoolean), "rename must not run during a redirect")
        dut.clock.step()
        dut.io.redirect.valid.poke(false.B)
        val (pc, cyc) = follow(dut, 1, _ => false).head
        assert(pc == 0x1010 && cyc == 3, s"pc ${pc.toHexString} after ${cyc + 1} cycles")
      }
    }
  }

  it should "shift the global history once per branch while the front end stalls" in {
    val rnd = new scala.util.Random(3)
    simulate(new Bench(Seq(BigInt("00000063", 16), nop, nop, nop))) { dut => // beq x0, x0, 0
      start(dut)
      dut.io.train.poke(true.B)
      dut.clock.step()
      dut.io.train.poke(false.B)
      val snaps = scala.collection.mutable.ArrayBuffer.empty[BigInt]
      var cyc   = 0
      while (snaps.size < 8 && cyc < 200) {
        dut.io.stall.poke((rnd.nextInt(3) != 0).B)
        if (dut.io.out(0).valid.peek().litToBoolean) {
          dut.io.out(0).predTaken.expect(true.B)
          snaps += dut.io.out(0).ghSnap.peek().litValue
        }
        dut.clock.step()
        cyc += 1
      }
      assert(snaps.toSeq == Seq.tabulate(8)(i => (BigInt(1) << i) - 1))
    }
  }

  it should "give a call the RAS snapshot that holds its own return address (item 0c)" in {
    // A mispredicted call restores its snapshot; taken before its own push, the return address is lost.
    simulate(new Bench(callLoop)) { dut =>
      start(dut)
      var seen = false
      for (_ <- 0 until 40 if !seen) {
        val o = dut.io.out(0)
        if (o.valid.peek().litToBoolean && o.pc.peek().litValue == 0x1000) {
          dut.io.outRas(0).sp.expect(1.U)
          dut.io.outRas(0).stack(0).expect(0x1004.U)
          seen = true
        }
        dut.clock.step()
      }
      assert(seen, "the call at 0x1000 never left rename")
    }
  }
}
