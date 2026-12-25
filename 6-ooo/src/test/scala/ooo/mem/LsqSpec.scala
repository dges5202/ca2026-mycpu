// SPDX-License-Identifier: MIT
package ooo.mem

import chisel3._
import chisel3.simulator.scalatest.ChiselSim
import chisel3.util.Valid
import ooo.config.CoreConfig
import org.scalatest.flatspec.AnyFlatSpec

class LsqHarness(readLatency: Int = 0)(implicit c: CoreConfig) extends Module {
  val lsq  = Module(new Lsq)
  val dmem = Module(new IdealDMem(sizeBytes = 4096, baseAddr = 0x1000, readLatencyCycles = readLatency))
  dmem.init.valid := false.B
  dmem.init.bits  := DontCare
  val io   = IO(new Bundle {
    val storeEnq    = Input(Vec(c.renameWidth, Valid(UInt(c.robTagBits.W))))
    val loadEnq     = Input(Vec(c.renameWidth, Valid(UInt(c.robTagBits.W))))
    val storeExec   = Input(Vec(c.storeIssueWidth, Valid(new StoreExecReq)))
    val storeDone   = Output(Vec(c.storeIssueWidth, Valid(UInt(c.robTagBits.W))))
    val loadExec    = Input(Vec(c.loadIssueWidth, Valid(new LoadExecReq)))
    val respHold    = Input(Bool())
    val loadResp    = Output(Valid(new LoadResp))
    val loadData    = Output(UInt(32.W)) // in the cycle after loadResp
    val violation   = Output(Valid(new LsqViolation))
    val violationInfo = Output(new LsqViolationInfo)
    val commit      = Input(Vec(c.commitWidth, Valid(new ooo.common.CommitRecord)))
    val flushTag    = Input(Valid(UInt(c.robTagBits.W)))
  })
  lsq.io.storeEnq    := io.storeEnq
  lsq.io.loadEnq     := io.loadEnq
  lsq.io.enqGo       := true.B
  lsq.io.respHoldNext := false.B // the tests enqueue only with room
  // The tests name ops by ROB tag; the LSQ wants each op's entry (D-135), as the core carries it: kept here per tag.
  val idxOf = Reg(Vec(1 << c.robTagBits, UInt(c.lsqIdxBits.W)))
  val kindOf = RegInit(VecInit(Seq.fill(1 << c.robTagBits)(0.U(2.W)))) // 1 store, 2 load, as the ROB's instruction says
  for (i <- 0 until c.renameWidth) {
    when(io.storeEnq(i).valid) { idxOf(io.storeEnq(i).bits) := lsq.io.storeEnqIdx(i); kindOf(io.storeEnq(i).bits) := 1.U }
    when(io.loadEnq(i).valid) { idxOf(io.loadEnq(i).bits) := lsq.io.loadEnqIdx(i); kindOf(io.loadEnq(i).bits) := 2.U }
  }
  lsq.io.storeExec   := io.storeExec
  for (p <- 0 until c.storeIssueWidth) lsq.io.storeExec(p).bits.idx := idxOf(io.storeExec(p).bits.robTag)
  io.storeDone       := lsq.io.storeDone
  lsq.io.loadExec    := io.loadExec
  for (p <- 0 until c.loadIssueWidth) lsq.io.loadExec(p).bits.idx := idxOf(io.loadExec(p).bits.robTag)
  lsq.io.respHold    := io.respHold
  io.loadResp        := lsq.io.loadResp
  io.loadData        := lsq.io.loadData
  io.violation       := lsq.io.violation
  io.violationInfo   := lsq.io.violationInfo
  lsq.io.commit      := io.commit
  for (s <- 0 until c.commitWidth) {
    val k = kindOf(io.commit(s).bits.robTag)
    lsq.io.commit(s).bits.lsqIdx := idxOf(io.commit(s).bits.robTag)
    lsq.io.commit(s).bits.inst   := Mux(k === 1.U, "b0100011".U(32.W), Mux(k === 2.U, "b0000011".U(32.W), 0.U))
  }
  lsq.io.flushTag    := io.flushTag
  dmem.io.read       <> lsq.io.dmemRead
  dmem.io.write      <> lsq.io.dmemWrite
  Lsq.tieOffDCache(lsq)
  // No device addresses in these tests (D-091).
  lsq.io.dev.req.ready  := true.B
  lsq.io.dev.resp.valid := false.B
  lsq.io.dev.resp.bits  := 0.U
  lsq.io.robHeadTag     := 0.U
  lsq.io.robHeadIdx     := idxOf(0)
  lsq.io.askTag         := 0.U // for the counters only
  lsq.io.askIdx         := 0.U
}

class LsqSpec extends AnyFlatSpec with ChiselSim {
  // Two ports of each kind, so that the width parameters are tested too.
  implicit val c: CoreConfig = ooo.TestConfig.base.copy(loadIssueWidth = 2, storeIssueWidth = 2)

  private def idle(dut: LsqHarness): Unit = {
    for (i <- 0 until c.renameWidth) {
      dut.io.storeEnq(i).valid.poke(false.B)
      dut.io.storeEnq(i).bits.poke(0.U)
      dut.io.loadEnq(i).valid.poke(false.B)
      dut.io.loadEnq(i).bits.poke(0.U)
    }
    for (p <- 0 until 2) {
      dut.io.storeExec(p).valid.poke(false.B)
      dut.io.storeExec(p).bits.robTag.poke(0.U)
      dut.io.storeExec(p).bits.addr.poke(0.U)
      dut.io.storeExec(p).bits.data.poke(0.U)
      dut.io.storeExec(p).bits.size.poke(0.U)
      dut.io.loadExec(p).valid.poke(false.B)
      dut.io.loadExec(p).bits.poke(0.U.asTypeOf(new LoadExecReq))
    }
    for (i <- 0 until c.commitWidth) {
      dut.io.commit(i).valid.poke(false.B)
      dut.io.commit(i).bits.robTag.poke(0.U)
    }
    dut.io.flushTag.valid.poke(false.B)
    dut.io.flushTag.bits.poke(0.U)
  }

  private def enqStore(dut: LsqHarness, lane: Int, tag: Int): Unit = {
    dut.io.storeEnq(lane).valid.poke(true.B)
    dut.io.storeEnq(lane).bits.poke(tag.U)
  }

  private def enqLoad(dut: LsqHarness, lane: Int, tag: Int): Unit = {
    dut.io.loadEnq(lane).valid.poke(true.B)
    dut.io.loadEnq(lane).bits.poke(tag.U)
  }

  private def execStore(dut: LsqHarness, p: Int, tag: Int, addr: Int, data: BigInt, size: Int): Unit = {
    dut.io.storeExec(p).valid.poke(true.B)
    dut.io.storeExec(p).bits.robTag.poke(tag.U)
    dut.io.storeExec(p).bits.addr.poke(addr.U)
    dut.io.storeExec(p).bits.data.poke(data.U)
    dut.io.storeExec(p).bits.size.poke(size.U)
  }

  private def execLoad(
      dut: LsqHarness,
      p: Int,
      tag: Int,
      addr: Int,
      size: Int,
      prd: Int,
      mdpWait: Boolean = false,
      unsigned: Boolean = false,
      pc: Long = 0
  ): Unit = {
    dut.io.loadExec(p).valid.poke(true.B)
    dut.io.loadExec(p).bits.robTag.poke(tag.U)
    dut.io.loadExec(p).bits.prd.poke(prd.U)
    dut.io.loadExec(p).bits.hasRd.poke(true.B)
    dut.io.loadExec(p).bits.addr.poke(addr.U)
    dut.io.loadExec(p).bits.size.poke(size.U)
    dut.io.loadExec(p).bits.unsigned.poke(unsigned.B)
    dut.io.loadExec(p).bits.mdpWait.poke(mdpWait.B)
    dut.io.loadExec(p).bits.pc.poke(pc.U)
  }

  "Lsq" should "forward byte-wise with partial overlap (sw then sb then lw) and hold a predicted load behind unknown stores" in {
    simulate(new LsqHarness) { dut =>
      idle(dut)
      dut.clock.step()

      // Dispatch stores 1 (sw @ 0x1100), 2 (sb @ 0x1101), then load 3
      enqStore(dut, 0, 1)
      enqStore(dut, 1, 2)
      dut.clock.step()
      idle(dut)
      enqLoad(dut, 0, 3)
      dut.clock.step()
      idle(dut)

      // Load 3 is predicted dependent: waits while stores 1 and 2 have no address
      execLoad(dut, 0, 3, 0x1100, 2, 35, mdpWait = true)
      dut.clock.step()
      idle(dut)
      dut.io.loadResp.valid.expect(false.B)

      execStore(dut, 0, 1, 0x1100, BigInt(0x11223344L), 2)
      execStore(dut, 1, 2, 0x1101, 0xaa, 0)
      dut.clock.step()
      idle(dut)
      // Stage cycle: stores apply (ROB completion); the load is still blocked this cycle
      dut.io.storeDone(0).valid.expect(true.B)
      dut.io.storeDone(0).bits.expect(1.U)
      dut.io.storeDone(1).valid.expect(true.B)
      dut.io.loadResp.valid.expect(false.B)
      dut.clock.step()
      // the wait on stores without address is from the last cycle's state (D-120): one cycle more
      dut.io.loadResp.valid.expect(false.B)
      dut.clock.step()

      dut.io.loadResp.valid.expect(true.B)
      dut.io.loadResp.bits.robTag.expect(3.U)
      dut.io.loadResp.bits.prd.expect(35.U)
      dut.io.violation.valid.expect(false.B)
      dut.clock.step()
      dut.io.loadData.expect(0x1122aa44L.U)

      // Commit 1, 2, then 3; stores drain to DMem
      dut.io.commit(0).valid.poke(true.B)
      dut.io.commit(0).bits.robTag.poke(1.U)
      dut.io.commit(1).valid.poke(true.B)
      dut.io.commit(1).bits.robTag.poke(2.U)
      dut.clock.step()
      idle(dut)
      dut.io.commit(0).valid.poke(true.B)
      dut.io.commit(0).bits.robTag.poke(3.U)
      dut.clock.step()
      idle(dut)
      dut.clock.step()

      // Load 5 (lb signed @ 0x1101) reads 0xaa from DMem -> 0xffffffaa
      enqLoad(dut, 0, 5)
      dut.clock.step()
      idle(dut)
      execLoad(dut, 0, 5, 0x1101, 0, 36)
      dut.clock.step()
      idle(dut)
      dut.io.loadResp.valid.expect(true.B)
      dut.clock.step()
      dut.io.loadData.expect(0xffffffaaL.U)
    }
  }

  it should "let an unpredicted load pass an unknown store and report the ordering violation" in {
    simulate(new LsqHarness) { dut =>
      idle(dut)
      dut.clock.step()
      enqStore(dut, 0, 1)
      enqLoad(dut, 1, 2)
      dut.clock.step()
      idle(dut)

      // Load 2 @ 0x1200 runs ahead of store 1 (address unknown) and reads 0 from memory
      execLoad(dut, 0, 2, 0x1200, 2, 40, pc = 0x80000010L)
      dut.clock.step()
      idle(dut)
      dut.io.loadResp.valid.expect(true.B)
      dut.clock.step()
      dut.io.loadData.expect(0.U)

      // Store 1 writes 0x1202 (byte): overlaps the word load -> violation on load 2
      execStore(dut, 0, 1, 0x1202, 0x5a, 0)
      dut.clock.step()
      idle(dut)
      if (c.violLate) { // reported from WB, two cycles after the store applies (D-150; the core takes it in the cycle after WB)
        dut.io.violation.valid.expect(false.B)
        dut.clock.step()
        dut.io.violation.valid.expect(false.B)
        dut.clock.step()
      }
      dut.io.violation.valid.expect(true.B)
      dut.io.violation.bits.robTag.expect(2.U)
      if (!c.violLate) dut.clock.step()
      dut.io.violationInfo.pc.expect(0x80000010L.U) // with violation in WB under violLate (D-150), else a cycle later (D-120)
    }
  }

  it should "not report a violation for a non-overlapping store" in {
    simulate(new LsqHarness) { dut =>
      idle(dut)
      dut.clock.step()
      enqStore(dut, 0, 1)
      enqLoad(dut, 1, 2)
      dut.clock.step()
      idle(dut)
      execLoad(dut, 0, 2, 0x1200, 1, 40) // half @ 0x1200..0x1201
      dut.clock.step()
      idle(dut)
      dut.io.loadResp.valid.expect(true.B)
      dut.clock.step()
      execStore(dut, 0, 1, 0x1202, 0x5a, 1) // half @ 0x1202..0x1203
      dut.clock.step()
      idle(dut)
      dut.io.storeDone(0).valid.expect(true.B)
      dut.io.violation.valid.expect(false.B)
    }
  }

  it should "cancel a staged store with a flush (no completion, address unknown after re-dispatch)" in {
    simulate(new LsqHarness) { dut =>
      idle(dut)
      dut.clock.step()
      enqStore(dut, 0, 4)
      enqLoad(dut, 1, 5)
      dut.clock.step()
      idle(dut)
      execStore(dut, 0, 4, 0x1300, 0x77, 0)
      dut.clock.step()
      idle(dut)
      dut.io.flushTag.valid.poke(true.B)
      dut.io.flushTag.bits.poke(3.U) // kills store 4 in its MT stage, and load 5
      dut.io.storeDone(0).valid.expect(false.B)
      dut.clock.step()
      idle(dut)
      enqStore(dut, 0, 4)
      enqLoad(dut, 1, 5)
      dut.clock.step()
      idle(dut)

      // A predicted load behind it still waits (address unknown)
      execLoad(dut, 0, 5, 0x1300, 0, 41, mdpWait = true)
      dut.clock.step()
      idle(dut)
      dut.io.loadResp.valid.expect(false.B)
      dut.clock.step()
      dut.io.loadResp.valid.expect(false.B)
    }
  }

  it should "drop the response of an in-flight read whose load was flushed" in {
    simulate(new LsqHarness(readLatency = 3)) { dut =>
      idle(dut)
      dut.clock.step()
      // Memory word @ 0x1400 = 0xcafe via a committed store
      enqStore(dut, 0, 1)
      dut.clock.step()
      idle(dut)
      execStore(dut, 0, 1, 0x1400, 0xcafe, 2)
      dut.clock.step()
      idle(dut)
      dut.clock.step()
      dut.io.commit(0).valid.poke(true.B)
      dut.io.commit(0).bits.robTag.poke(1.U)
      dut.clock.step()
      idle(dut)
      dut.clock.step()

      // Load 2 @ 0x1000 (value 0) starts a 3-cycle read, then is flushed
      enqLoad(dut, 0, 2)
      dut.clock.step()
      idle(dut)
      execLoad(dut, 0, 2, 0x1000, 2, 42)
      dut.clock.step()
      idle(dut) // read starts this cycle
      dut.clock.step()
      dut.io.flushTag.valid.poke(true.B)
      dut.io.flushTag.bits.poke(1.U)
      dut.clock.step()
      idle(dut)

      // Load 2 re-dispatched with the same tag, now @ 0x1400
      enqLoad(dut, 0, 2)
      dut.clock.step()
      idle(dut)
      execLoad(dut, 0, 2, 0x1400, 2, 43)
      dut.clock.step()
      idle(dut)

      var seen = false
      for (_ <- 0 until 12) {
        val now = dut.io.loadResp.valid.peek().litToBoolean
        if (now) dut.io.loadResp.bits.prd.expect(43.U)
        dut.clock.step()
        if (now) { dut.io.loadData.expect(0xcafe.U); seen = true }
      }
      assert(seen, "re-issued load never responded")
    }
  }

  it should "leave a committed store alone when a younger instruction gets the same tag" in {
    // A committed store can wait for the D$ while the ROB goes round twice; then its tag is in use again.
    simulate(new Lsq(dcache = true)) { dut =>
      val io = dut.io
      io.storeEnq.foreach { e => e.valid.poke(false.B); e.bits.poke(5.U) }
      io.loadEnq.foreach { e => e.valid.poke(false.B); e.bits.poke(0.U) }
      io.storeExec.foreach { e => e.valid.poke(false.B); e.bits.poke(0.U.asTypeOf(new StoreExecReq)) }
      io.loadExec.foreach { e => e.valid.poke(false.B); e.bits.poke(0.U.asTypeOf(new LoadExecReq)) }
      io.commit.foreach { e => e.valid.poke(false.B); e.bits.poke(0.U.asTypeOf(new ooo.common.CommitRecord)) }
      io.respHold.poke(false.B); io.flushTag.valid.poke(false.B); io.flushTag.bits.poke(0.U); io.robHeadTag.poke(0.U)
      io.enqGo.poke(true.B)
      io.dmemRead.respValid.poke(false.B); io.dmemRead.data.poke(0.U)
      io.dev.req.ready.poke(false.B); io.dev.resp.valid.poke(false.B); io.dev.resp.bits.poke(0.U)
      val d = io.dcLoad
      Seq(d.hit, d.alloc, d.conflict, d.conflictSameLine, d.full).foreach(_.poke(false.B))
      Seq(d.data, d.allocId, d.conflictId).foreach(_.poke(0.U))
      d.mshrValid.foreach(_.poke(false.B)); d.mshrHasLine.foreach(_.poke(false.B)); d.mshrHasLineNext.foreach(_.poke(false.B))
      io.dcStore.done.poke(false.B) // the D$ does not take the store

      var nextIdx = 0 // the SQ entry the store gets (D-135: the core carries it with the op)
      def store(addr: Int, data: Int): Unit = { // both stores get tag 5
        io.storeEnq(0).valid.poke(true.B); dut.clock.step(); io.storeEnq(0).valid.poke(false.B)
        io.storeExec(0).valid.poke(true.B)
        io.storeExec(0).bits.robTag.poke(5.U); io.storeExec(0).bits.size.poke(2.U); io.storeExec(0).bits.idx.poke(nextIdx.U)
        nextIdx += 1
        io.storeExec(0).bits.addr.poke(addr.U); io.storeExec(0).bits.data.poke(data.U)
        dut.clock.step(); io.storeExec(0).valid.poke(false.B); dut.clock.step()
      }
      def commitTag5(isStore: Boolean): Unit = {
        io.commit(0).valid.poke(true.B); io.commit(0).bits.robTag.poke(5.U)
        io.commit(0).bits.inst.poke((if (isStore) 0x23 else 0x13).U); io.commit(0).bits.lsqIdx.poke(1.U)
        io.commitStore(0).valid.expect(isStore.B)
        if (isStore) io.commitStore(0).bits.addr.expect(0x2000.U)
        dut.clock.step(); io.commit(0).valid.poke(false.B)
      }
      def atDCache(addr: Int): Unit = { io.dcStore.req.valid.expect(true.B); io.dcStore.req.bits.addr.expect(addr.U) }

      store(0x1000, 11)
      io.commit(0).valid.poke(true.B); io.commit(0).bits.robTag.poke(5.U)
      io.commit(0).bits.inst.poke(0x23.U); io.commit(0).bits.lsqIdx.poke(0.U)
      io.commitStore(0).bits.addr.expect(0x1000.U)
      dut.clock.step(); io.commit(0).valid.poke(false.B)
      atDCache(0x1000)
      commitTag5(isStore = false) // an instruction that is no store
      store(0x2000, 22)
      atDCache(0x1000) // not overwritten
      io.dcStore.req.bits.data.expect(11.U)
      commitTag5(isStore = true)
      io.dcStore.done.poke(true.B); dut.clock.step(); io.dcStore.done.poke(false.B)
      atDCache(0x2000)
      io.dcStore.req.bits.data.expect(22.U)
    }
  }
}
