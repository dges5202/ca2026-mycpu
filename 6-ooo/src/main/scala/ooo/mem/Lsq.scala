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
  */
class Lsq(implicit c: CoreConfig) extends Module {
  require(isPow2(c.sqEntries) && isPow2(c.lqEntries))
  val sqIdxBits = log2Ceil(c.sqEntries)

  val io = IO(new Bundle {
    // Allocate SQ entries at dispatch (in program order)
    val storeEnq  = Input(Vec(c.renameWidth, Valid(UInt(c.robTagBits.W))))
    val sqReady   = Output(Bool())
    // Store address + data from AGU/EX
    val storeExec = Input(Vec(2, Valid(new StoreExecReq)))
    // Load request from AGU/EX -> buffered in LQ until older stores have addrValid
    val loadExec  = Input(Vec(2, Valid(new LoadExecReq)))
    val lqReady   = Output(Bool())
    // Completed load response (1/cycle)
    val loadResp  = Output(Valid(new LoadResp))
    // Commit notifications (marks matching SQ entries committed)
    val commit    = Input(Vec(c.commitWidth, Valid(new CommitRecord)))
    /** Combinational peek: store payload for each commit slot's robTag (if any). */
    val commitStore = Output(Vec(c.commitWidth, Valid(new CommitStorePeek)))
    // Flush strictly younger than flushTag
    val flushTag  = Input(Valid(UInt(c.robTagBits.W)))
    // Memory interface
    val dmemRead  = Flipped(new DMemReadPort)
    val dmemWrite = Flipped(new DMemWritePort)
  })

  // ---- Store Queue (circular FIFO) ----
  val sq     = RegInit(VecInit(Seq.fill(c.sqEntries)(0.U.asTypeOf(new SqEntry))))
  val sqHead = RegInit(0.U(sqIdxBits.W))
  val sqTail = RegInit(0.U(sqIdxBits.W))

  val sqCount = PopCount(VecInit(sq.map(_.valid)).asUInt)
  io.sqReady := (sqCount <= (c.sqEntries - c.renameWidth).U) && !io.flushTag.valid

  // Enqueue new stores at sqTail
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

  // Fill store address/data on execute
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

  // Mark committed stores + same-cycle peek for commitTrace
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

  // Drain oldest committed store at sqHead to DMem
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

  // Flush uncommitted younger stores (rewind sqTail past squashed entries)
  when(io.flushTag.valid) {
    for (i <- 0 until c.sqEntries) {
      when(sq(i).valid && !sq(i).committed && AgeTag.isOlder(io.flushTag.bits, sq(i).robTag, c.robTagBits)) {
        sq(i).valid := false.B
      }
    }
    // Recompute sqTail as head + count of surviving entries
    val surviving = PopCount(VecInit((0 until c.sqEntries).map { i =>
      sq(i).valid && (sq(i).committed || !AgeTag.isOlder(io.flushTag.bits, sq(i).robTag, c.robTagBits))
    }).asUInt)
    val nextHead = Mux(doDrain, sqHead + 1.U, sqHead)
    val adjSurv  = Mux(doDrain, surviving - 1.U, surviving)
    sqTail := nextHead + adjSurv(sqIdxBits - 1, 0)
  }

  // ---- Load Queue (unordered buffer) ----
  val lq = RegInit(VecInit(Seq.fill(c.lqEntries)(0.U.asTypeOf(new LqEntry))))
  val lqCount = PopCount(VecInit(lq.map(_.valid)).asUInt)
  io.lqReady := (lqCount <= (c.lqEntries - 2).U) && !io.flushTag.valid

  // Check for each LQ entry whether all older SQ entries have addrValid
  val lqReadyVec = VecInit((0 until c.lqEntries).map { li =>
    val le = lq(li)
    val blockedByStore = VecInit((0 until c.sqEntries).map { si =>
      val se      = sq(si)
      val isOlder = se.committed || AgeTag.isOlder(se.robTag, le.robTag, c.robTagBits)
      se.valid && isOlder && !se.addrValid
    }).asUInt.orR
    le.valid && !blockedByStore && !io.flushTag.valid
  })

  val hasReadyLoad = lqReadyVec.asUInt.orR
  val pickIdx      = PriorityEncoder(lqReadyVec)
  val pickLoad     = lq(pickIdx)

  io.dmemRead.addr := pickLoad.addr
  val memWord      = io.dmemRead.data

  // Byte-wise oldest-to-newest SQ forwarding (handles partial overlap!)
  val fwdBytes = Wire(Vec(4, UInt(8.W)))
  for (b <- 0 until 4) {
    val byteAddr = pickLoad.addr + b.U
    var curByte  = memWord(8 * (b + 1) - 1, 8 * b)
    for (step <- 0 until c.sqEntries) {
      val si      = (sqHead + step.U)(sqIdxBits - 1, 0)
      val se      = sq(si)
      val isOlder = se.committed || AgeTag.isOlder(se.robTag, pickLoad.robTag, c.robTagBits)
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
  val extData = MuxLookup(pickLoad.size, rawWord)(
    Seq(
      0.U -> Mux(pickLoad.unsigned, Cat(0.U(24.W), rawWord(7, 0)), Cat(Fill(24, rawWord(7)), rawWord(7, 0))),
      1.U -> Mux(pickLoad.unsigned, Cat(0.U(16.W), rawWord(15, 0)), Cat(Fill(16, rawWord(15)), rawWord(15, 0))),
      2.U -> rawWord
    )
  )

  io.loadResp.valid       := hasReadyLoad
  io.loadResp.bits.robTag := pickLoad.robTag
  io.loadResp.bits.prd    := pickLoad.prd
  io.loadResp.bits.hasRd  := pickLoad.hasRd
  io.loadResp.bits.data   := extData

  // Free slot selection for incoming loadExec (up to 2/cycle)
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

  // Update LQ entries
  for (i <- 0 until c.lqEntries) {
    val isYounger = io.flushTag.valid && lq(i).valid && AgeTag.isOlder(io.flushTag.bits, lq(i).robTag, c.robTagBits)
    val isDone    = hasReadyLoad && (pickIdx === i.U)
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
