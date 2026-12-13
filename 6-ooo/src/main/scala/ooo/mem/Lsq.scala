// SPDX-License-Identifier: MIT
package ooo.mem

import chisel3._
import chisel3.util._
import ooo.common.{AgeTag, CommitRecord}
import ooo.config.CoreConfig

class SqEntry(implicit c: CoreConfig) extends Bundle {
  val valid     = Bool()
  val robTag    = UInt(c.robTagBits.W)
  val addrValid = Bool()
  val addr      = UInt(32.W)
  val data      = UInt(32.W)
  val size      = UInt(2.W) // 0=B, 1=H, 2=W
  val committed = Bool()
}

class LqEntry(implicit c: CoreConfig) extends Bundle {
  val valid    = Bool()
  val robTag   = UInt(c.robTagBits.W)
  val prd      = UInt(c.prfIdxBits.W)
  val hasRd    = Bool()
  val addr     = UInt(32.W)
  val size     = UInt(2.W)
  val unsigned = Bool()
}

class StoreExecReq(implicit c: CoreConfig) extends Bundle {
  val robTag = UInt(c.robTagBits.W)
  val addr   = UInt(32.W)
  val data   = UInt(32.W)
  val size   = UInt(2.W)
}

class LoadExecReq(implicit c: CoreConfig) extends Bundle {
  val robTag   = UInt(c.robTagBits.W)
  val prd      = UInt(c.prfIdxBits.W)
  val hasRd    = Bool()
  val addr     = UInt(32.W)
  val size     = UInt(2.W)
  val unsigned = Bool()
}

class LoadResp(implicit c: CoreConfig) extends Bundle {
  val robTag = UInt(c.robTagBits.W)
  val prd    = UInt(c.prfIdxBits.W)
  val hasRd  = Bool()
  val data   = UInt(32.W)
}

/** Same-cycle peek of a committed store's mem payload (for commitTrace). */
class CommitStorePeek extends Bundle {
  val addr  = UInt(32.W)
  val data  = UInt(32.W)
  val bytes = UInt(3.W)
}

/** Parameterized Load/Store Queue with byte-wise store-to-load forwarding
  * (including partial overlap) and non-speculative in-order store drain.
  * Supports delayed IdealDMem reads via `respValid` (D-064).
  */
class Lsq(implicit c: CoreConfig) extends Module {
  require(isPow2(c.sqEntries) && isPow2(c.lqEntries))
  val sqIdxBits = log2Ceil(c.sqEntries)
  val lqIdxBits = log2Ceil(c.lqEntries)

  val io = IO(new Bundle {
    val storeEnq  = Input(Vec(c.renameWidth, Valid(UInt(c.robTagBits.W))))
    val sqReady   = Output(Bool())
    val storeExec = Input(Vec(2, Valid(new StoreExecReq)))
    val loadExec  = Input(Vec(2, Valid(new LoadExecReq)))
    val lqReady   = Output(Bool())
    val loadResp  = Output(Valid(new LoadResp))
    val commit    = Input(Vec(c.commitWidth, Valid(new CommitRecord)))
    val commitStore = Output(Vec(c.commitWidth, Valid(new CommitStorePeek)))
    val flushTag  = Input(Valid(UInt(c.robTagBits.W)))
    /** When set with flushTag: kill younger LQ / clear SQ addrValid; keep SQ allocations (load-miss replay). */
    val flushKeepSq = Input(Bool())
    val dmemRead  = Flipped(new DMemReadPort)
    val dmemWrite = Flipped(new DMemWritePort)
  })

  // ---- Store Queue (circular FIFO) ----
  val sq     = RegInit(VecInit(Seq.fill(c.sqEntries)(0.U.asTypeOf(new SqEntry))))
  val sqHead = RegInit(0.U(sqIdxBits.W))
  val sqTail = RegInit(0.U(sqIdxBits.W))

  val sqCount = PopCount(VecInit(sq.map(_.valid)).asUInt)
  io.sqReady := (sqCount <= (c.sqEntries - c.renameWidth).U) && !io.flushTag.valid

  var sTail = sqTail
  for (i <- 0 until c.renameWidth) {
    val doEnq = io.storeEnq(i).valid && io.sqReady
    when(doEnq) {
      val e = Wire(new SqEntry)
      e := 0.U.asTypeOf(new SqEntry)
      e.valid  := true.B
      e.robTag := io.storeEnq(i).bits
      sq(sTail) := e
    }
    sTail = Mux(doEnq, sTail + 1.U, sTail)
  }
  sqTail := sTail

  for (p <- 0 until 2) {
    val se = io.storeExec(p)
    when(se.valid) {
      for (i <- 0 until c.sqEntries) {
        when(sq(i).valid && sq(i).robTag === se.bits.robTag) {
          sq(i).addrValid := true.B
          sq(i).addr      := se.bits.addr
          sq(i).data      := se.bits.data
          sq(i).size      := se.bits.size
        }
      }
    }
  }

  for (s <- 0 until c.commitWidth) {
    val cm = io.commit(s)
    val hit = Wire(Vec(c.sqEntries, Bool()))
    val hitAddr = Wire(Vec(c.sqEntries, UInt(32.W)))
    val hitData = Wire(Vec(c.sqEntries, UInt(32.W)))
    val hitBytes = Wire(Vec(c.sqEntries, UInt(3.W)))
    for (i <- 0 until c.sqEntries) {
      val matchTag = sq(i).valid && sq(i).addrValid && sq(i).robTag === cm.bits.robTag
      hit(i) := matchTag
      hitAddr(i) := sq(i).addr
      hitData(i) := sq(i).data
      hitBytes(i) := MuxLookup(sq(i).size, 1.U(3.W))(Seq(0.U -> 1.U, 1.U -> 2.U, 2.U -> 4.U))
    }
    val anyHit = hit.asUInt.orR
    io.commitStore(s).valid      := cm.valid && anyHit
    io.commitStore(s).bits.addr  := Mux1H(hit, hitAddr)
    io.commitStore(s).bits.data  := Mux1H(hit, hitData)
    io.commitStore(s).bits.bytes := Mux1H(hit, hitBytes)

    when(cm.valid) {
      for (i <- 0 until c.sqEntries) {
        when(sq(i).valid && sq(i).robTag === cm.bits.robTag) {
          sq(i).committed := true.B
        }
      }
    }
  }

  val headStore = sq(sqHead)
  val doDrain   = headStore.valid && headStore.committed && headStore.addrValid
  io.dmemWrite.en   := doDrain
  io.dmemWrite.addr := headStore.addr
  io.dmemWrite.data := headStore.data
  io.dmemWrite.size := headStore.size
  when(doDrain) {
    sq(sqHead).valid := false.B
    sqHead           := sqHead + 1.U
  }

  when(io.flushTag.valid) {
    for (i <- 0 until c.sqEntries) {
      val younger = sq(i).valid && !sq(i).committed && AgeTag.isOlder(io.flushTag.bits, sq(i).robTag, c.robTagBits)
      when(younger) {
        when(io.flushKeepSq) {
          sq(i).addrValid := false.B
        }.otherwise {
          sq(i).valid := false.B
        }
      }
    }
    when(!io.flushKeepSq) {
      val surviving = PopCount(VecInit((0 until c.sqEntries).map { i =>
        sq(i).valid && (sq(i).committed || !AgeTag.isOlder(io.flushTag.bits, sq(i).robTag, c.robTagBits))
      }).asUInt)
      val nextHead = Mux(doDrain, sqHead + 1.U, sqHead)
      val adjSurv  = Mux(doDrain, surviving - 1.U, surviving)
      sqTail := nextHead + adjSurv(sqIdxBits - 1, 0)
    }
  }

  // ---- Load Queue ----
  val lq = RegInit(VecInit(Seq.fill(c.lqEntries)(0.U.asTypeOf(new LqEntry))))
  val lqCount = PopCount(VecInit(lq.map(_.valid)).asUInt)
  io.lqReady := (lqCount <= (c.lqEntries - 2).U) && !io.flushTag.valid

  val waitValid = RegInit(false.B)
  val waitIdx   = RegInit(0.U(lqIdxBits.W))

  val lqReadyVec = VecInit((0 until c.lqEntries).map { li =>
    val le = lq(li)
    val blockedByStore = VecInit((0 until c.sqEntries).map { si =>
      val se      = sq(si)
      val isOlder = se.committed || AgeTag.isOlder(se.robTag, le.robTag, c.robTagBits)
      se.valid && isOlder && !se.addrValid
    }).asUInt.orR
    le.valid && !blockedByStore && !io.flushTag.valid && !(waitValid && waitIdx === li.U)
  })

  val hasReadyLoad = lqReadyVec.asUInt.orR
  val pickIdx      = PriorityEncoder(lqReadyVec)
  val canStart     = hasReadyLoad && !waitValid

  val activeIdx  = Mux(waitValid, waitIdx, pickIdx)
  val activeLoad = lq(activeIdx)

  io.dmemRead.addr     := activeLoad.addr
  io.dmemRead.reqValid := canStart || waitValid

  // Latency 0: respValid same cycle as canStart. Latency N: after waitValid.
  val respFire = io.dmemRead.respValid && (waitValid || canStart)
  val respIdx  = Mux(waitValid, waitIdx, pickIdx)
  val respLoad = lq(respIdx)
  val memWord  = io.dmemRead.data

  when(canStart && !io.dmemRead.respValid) {
    waitValid := true.B
    waitIdx   := pickIdx
  }
  when(waitValid && io.dmemRead.respValid) {
    waitValid := false.B
  }
  when(io.flushTag.valid && waitValid) {
    val waiting = lq(waitIdx)
    when(AgeTag.isOlder(io.flushTag.bits, waiting.robTag, c.robTagBits)) {
      waitValid := false.B
    }
  }

  val fwdBytes = Wire(Vec(4, UInt(8.W)))
  for (b <- 0 until 4) {
    val byteAddr = respLoad.addr + b.U
    var curByte  = memWord(8 * (b + 1) - 1, 8 * b)
    for (step <- 0 until c.sqEntries) {
      val si      = (sqHead + step.U)(sqIdxBits - 1, 0)
      val se      = sq(si)
      val isOlder = se.committed || AgeTag.isOlder(se.robTag, respLoad.robTag, c.robTagBits)
      val nBytes  = MuxLookup(se.size, 1.U(3.W))(Seq(0.U -> 1.U, 1.U -> 2.U, 2.U -> 4.U))
      val diff    = byteAddr - se.addr
      val hit     = se.valid && se.addrValid && isOlder && (diff < nBytes)
      val stByte  = MuxLookup(diff(1, 0), se.data(7, 0))(
        Seq(
          0.U -> se.data(7, 0),
          1.U -> se.data(15, 8),
          2.U -> se.data(23, 16),
          3.U -> se.data(31, 24)
        )
      )
      curByte = Mux(hit, stByte, curByte)
    }
    fwdBytes(b) := curByte
  }

  val rawWord = Cat(fwdBytes(3), fwdBytes(2), fwdBytes(1), fwdBytes(0))
  val extData = MuxLookup(respLoad.size, rawWord)(
    Seq(
      0.U -> Mux(respLoad.unsigned, Cat(0.U(24.W), rawWord(7, 0)), Cat(Fill(24, rawWord(7)), rawWord(7, 0))),
      1.U -> Mux(respLoad.unsigned, Cat(0.U(16.W), rawWord(15, 0)), Cat(Fill(16, rawWord(15)), rawWord(15, 0))),
      2.U -> rawWord
    )
  )

  io.loadResp.valid       := respFire
  io.loadResp.bits.robTag := respLoad.robTag
  io.loadResp.bits.prd    := respLoad.prd
  io.loadResp.bits.hasRd  := respLoad.hasRd
  io.loadResp.bits.data   := extData

  val lqEnqMask = Wire(Vec(2, UInt(c.lqEntries.W)))
  var lqFree    = ~VecInit(lq.map(_.valid)).asUInt
  for (p <- 0 until 2) {
    val flushed = io.flushTag.valid && AgeTag.isOlder(io.flushTag.bits, io.loadExec(p).bits.robTag, c.robTagBits)
    val doEnq   = io.loadExec(p).valid && !flushed
    val idx     = PriorityEncoder(lqFree)
    val oh      = UIntToOH(idx, c.lqEntries)
    lqEnqMask(p) := Mux(doEnq, oh, 0.U(c.lqEntries.W))
    lqFree        = lqFree & ~lqEnqMask(p)
  }

  for (i <- 0 until c.lqEntries) {
    val isYounger = io.flushTag.valid && lq(i).valid && AgeTag.isOlder(io.flushTag.bits, lq(i).robTag, c.robTagBits)
    val isDone    = respFire && (respIdx === i.U)
    val enq0      = lqEnqMask(0)(i)
    val enq1      = lqEnqMask(1)(i)
    when(isYounger || isDone) {
      lq(i).valid := false.B
    }.elsewhen(enq0 || enq1) {
      val src = Mux(enq0, io.loadExec(0).bits, io.loadExec(1).bits)
      lq(i).valid    := true.B
      lq(i).robTag   := src.robTag
      lq(i).prd      := src.prd
      lq(i).hasRd    := src.hasRd
      lq(i).addr     := src.addr
      lq(i).size     := src.size
      lq(i).unsigned := src.unsigned
    }
  }
}
