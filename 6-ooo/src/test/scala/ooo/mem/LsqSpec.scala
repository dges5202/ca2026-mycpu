// SPDX-License-Identifier: MIT
package ooo.mem

import chisel3._
import chisel3.simulator.scalatest.ChiselSim
import ooo.config.CoreConfig
import org.scalatest.flatspec.AnyFlatSpec

class LsqHarness(implicit c: CoreConfig) extends Module {
  val lsq  = Module(new Lsq)
  val dmem = Module(new IdealDMem(sizeBytes = 4096, baseAddr = 0x1000))
  val io   = IO(new Bundle {
    val storeEnq  = Input(Vec(c.renameWidth, chisel3.util.Valid(UInt(c.robTagBits.W))))
    val storeExec = Input(Vec(2, chisel3.util.Valid(new StoreExecReq)))
    val loadExec  = Input(Vec(2, chisel3.util.Valid(new LoadExecReq)))
    val loadResp  = Output(chisel3.util.Valid(new LoadResp))
    val commit    = Input(Vec(c.commitWidth, chisel3.util.Valid(new ooo.common.CommitRecord)))
    val flushTag  = Input(chisel3.util.Valid(UInt(c.robTagBits.W)))
  })
  lsq.io.storeEnq    := io.storeEnq
  lsq.io.storeExec   := io.storeExec
  lsq.io.loadExec    := io.loadExec
  io.loadResp        := lsq.io.loadResp
  lsq.io.commit      := io.commit
  lsq.io.flushTag    := io.flushTag
  lsq.io.flushKeepSq := false.B
  dmem.io.read       <> lsq.io.dmemRead
  dmem.io.write      <> lsq.io.dmemWrite
}

class LsqSpec extends AnyFlatSpec with ChiselSim {
  implicit val c: CoreConfig = CoreConfig.RsdMatched

  private def idle(dut: LsqHarness): Unit = {
    for (i <- 0 until c.renameWidth) {
      dut.io.storeEnq(i).valid.poke(false.B)
      dut.io.storeEnq(i).bits.poke(0.U)
    }
    for (p <- 0 until 2) {
      dut.io.storeExec(p).valid.poke(false.B)
      dut.io.storeExec(p).bits.robTag.poke(0.U)
      dut.io.storeExec(p).bits.addr.poke(0.U)
      dut.io.storeExec(p).bits.data.poke(0.U)
      dut.io.storeExec(p).bits.size.poke(0.U)
      dut.io.loadExec(p).valid.poke(false.B)
      dut.io.loadExec(p).bits.robTag.poke(0.U)
      dut.io.loadExec(p).bits.prd.poke(0.U)
      dut.io.loadExec(p).bits.hasRd.poke(false.B)
      dut.io.loadExec(p).bits.addr.poke(0.U)
      dut.io.loadExec(p).bits.size.poke(0.U)
      dut.io.loadExec(p).bits.unsigned.poke(false.B)
    }
    for (i <- 0 until c.commitWidth) {
      dut.io.commit(i).valid.poke(false.B)
      dut.io.commit(i).bits.robTag.poke(0.U)
    }
    dut.io.flushTag.valid.poke(false.B)
    dut.io.flushTag.bits.poke(0.U)
  }

  "Lsq" should "forward byte-wise with partial overlap (sw then sb then lw) and stall on unknown older store" in {
    simulate(new LsqHarness) { dut =>
      idle(dut)
      dut.clock.step()

      // Dispatch 2 stores: robTag 1 (sw @ 0x1100), robTag 2 (sb @ 0x1101)
      dut.io.storeEnq(0).valid.poke(true.B)
      dut.io.storeEnq(0).bits.poke(1.U)
      dut.io.storeEnq(1).valid.poke(true.B)
      dut.io.storeEnq(1).bits.poke(2.U)
      dut.clock.step()
      idle(dut)

      // Load robTag 3 (lw @ 0x1100) arrives while stores have unknown addr -> must wait
      dut.io.loadExec(0).valid.poke(true.B)
      dut.io.loadExec(0).bits.robTag.poke(3.U)
      dut.io.loadExec(0).bits.prd.poke(35.U)
      dut.io.loadExec(0).bits.hasRd.poke(true.B)
      dut.io.loadExec(0).bits.addr.poke(0x1100.U)
      dut.io.loadExec(0).bits.size.poke(2.U) // word
      dut.io.loadExec(0).bits.unsigned.poke(false.B)
      dut.clock.step()
      idle(dut)

      // Still blocked because store 1 & 2 have !addrValid
      dut.io.loadResp.valid.expect(false.B)

      // Execute both stores: sw 0x11223344 @ 0x1100, sb 0xaa @ 0x1101
      dut.io.storeExec(0).valid.poke(true.B)
      dut.io.storeExec(0).bits.robTag.poke(1.U)
      dut.io.storeExec(0).bits.addr.poke(0x1100.U)
      dut.io.storeExec(0).bits.data.poke(0x11223344L.U)
      dut.io.storeExec(0).bits.size.poke(2.U)

      dut.io.storeExec(1).valid.poke(true.B)
      dut.io.storeExec(1).bits.robTag.poke(2.U)
      dut.io.storeExec(1).bits.addr.poke(0x1101.U)
      dut.io.storeExec(1).bits.data.poke(0xaa.U)
      dut.io.storeExec(1).bits.size.poke(0.U)
      dut.clock.step()
      idle(dut)

      // Now load 3 wakes up and gets byte-wise merged 0x1122aa44!
      dut.io.loadResp.valid.expect(true.B)
      dut.io.loadResp.bits.robTag.expect(3.U)
      dut.io.loadResp.bits.prd.expect(35.U)
      dut.io.loadResp.bits.data.expect(0x1122aa44L.U)
      dut.clock.step()

      // Commit store 1 & 2 -> drain to DMem
      dut.io.commit(0).valid.poke(true.B)
      dut.io.commit(0).bits.robTag.poke(1.U)
      dut.io.commit(1).valid.poke(true.B)
      dut.io.commit(1).bits.robTag.poke(2.U)
      dut.clock.step()
      idle(dut)
      dut.clock.step() // drain store 1
      dut.clock.step() // drain store 2

      // New load robTag 5 (lb signed @ 0x1101) reads 0xaa from DMem -> sign-extended 0xffffffaa
      dut.io.loadExec(0).valid.poke(true.B)
      dut.io.loadExec(0).bits.robTag.poke(5.U)
      dut.io.loadExec(0).bits.prd.poke(36.U)
      dut.io.loadExec(0).bits.hasRd.poke(true.B)
      dut.io.loadExec(0).bits.addr.poke(0x1101.U)
      dut.io.loadExec(0).bits.size.poke(0.U)
      dut.io.loadExec(0).bits.unsigned.poke(false.B)
      dut.clock.step()
      idle(dut)

      dut.io.loadResp.valid.expect(true.B)
      dut.io.loadResp.bits.data.expect(0xffffffaaL.U)
    }
  }
}
