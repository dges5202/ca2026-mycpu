// SPDX-License-Identifier: MIT
package ooo.frontend

import chisel3._
import chisel3.util._
import ooo.common.LineMemPort
import ooo.config.CoreConfig
import ooo.mem.{MemEntryReq, MemEntryResp}

/** RSD's I-cache (`ICache.sv`): `icacheWays` ways of `icacheBytes / icacheWays` bytes, one memory entry per
  * line (8 bytes, `MemoryAccessController` requires it), not-recently-used replacement, one miss at a time.
  *
  * Timing as RSD. RSD reads the arrays in NextPC and compares the tag in Fetch; here `fetch.req` is looked
  * up when it is made and answered in the same cycle (as [[IdealICache]]), and `Fetch` registers the line:
  * the same cycles. A request that misses is not taken, so `Fetch` asks again every cycle, which is RSD's
  * stall. The state machine runs on RSD's own phases (`phase`); a request may hit only if RSD would be in
  * `READ_CACHE` in the next cycle (the Fetch-stage cycle of the request).
  *
  * Miss: RSD sees it in Fetch and asks the memory in the cycle after (`MISS_READ_MEM_REQUEST`), waits for
  * the entry (`MISS_READ_MEM_RECEIVE`), writes the line (`MISS_WRITE_CACHE`) and reads again.
  *
  * Difference: RSD picks the way to evict from the NRU state of the set that NextPC reads in the cycle
  * before the line comes back (usually the missed set, since fetch waits on it); here, of the missed set.
  *
  * @param inRange the address is in memory; outside it, a request is answered at once with `fault`
  */
class ICache(serialBits: Int, inRange: UInt => Bool)(implicit c: CoreConfig) extends Module {
  val ways     = c.icacheWays
  val sets     = c.icacheBytes / ways / c.icacheLineBytes
  val offBits  = log2Ceil(c.icacheLineBytes)
  val setBits  = log2Ceil(sets)
  val tagBits  = 32 - setBits - offBits
  require(c.icacheLineBytes == 8, "a line must be one 64-bit memory entry (RSD MemoryAccessController)")
  require(isPow2(ways) && ways >= 1)

  val io = IO(new Bundle {
    val fetch     = Flipped(new LineMemPort(c.icacheLineBytes))
    val mem       = Decoupled(new MemEntryReq)
    val memSerial = Input(UInt(serialBits.W)) // serial of a request taken in this cycle
    val memResp   = Flipped(Valid(new MemEntryResp(serialBits)))
    /** Cycles in which a miss started (RSD sees it in Fetch), for the event counters. */
    val missStart = Output(Bool())
  })

  def setOf(a: UInt): UInt = a(setBits + offBits - 1, offBits)
  def tagOf(a: UInt): UInt = a(31, setBits + offBits)

  class Way extends Bundle {
    val valid = Bool()
    val tag   = UInt(tagBits.W)
    val data  = UInt(64.W)
  }
  val arr = Seq.fill(ways)(RegInit(VecInit(Seq.fill(sets)(0.U.asTypeOf(new Way)))))
  val nru = RegInit(VecInit(Seq.fill(sets)(0.U(ways.W)))) // RSD NRUAccessStatePath: one bit per way

  object Phase extends ChiselEnum {
    val Read, MissReq, MissRecv, MissWrite = Value
  }
  val phase    = RegInit(Phase.Read)
  val missSet  = Reg(UInt(setBits.W))
  val missTag  = Reg(UInt(tagBits.W))
  val missReqV = RegInit(false.B) // RSD regMissValid
  val serial   = Reg(UInt(serialBits.W))

  // ---- lookup of the request (RSD: read in NextPC, compared in Fetch) ----
  val req     = io.fetch.req
  val rSet    = setOf(req.bits.addr)
  val rTag    = tagOf(req.bits.addr)
  val hitVec  = VecInit(arr.map(a => a(rSet).valid && a(rSet).tag === rTag))
  val hitWay  = PriorityEncoder(hitVec)
  val arrHit  = hitVec.asUInt.orR
  val outside = !inRange(req.bits.addr)

  // RSD's Fetch stage in this cycle: the request of the last cycle, if it was not taken.
  val ifMiss   = RegNext(req.valid && !req.ready && !outside, false.B)
  val ifAddr   = RegNext(req.bits.addr)
  val newMiss  = phase === Phase.Read && ifMiss
  io.missStart := newMiss
  // RSD's phase in the next cycle, when this request is in Fetch
  val nextRead = (phase === Phase.Read && !newMiss) || phase === Phase.MissWrite

  req.ready := outside || (arrHit && nextRead)
  io.fetch.resp.valid      := req.fire
  io.fetch.resp.bits.data  := Mux1H(hitVec, arr.map(_(rSet).data))
  io.fetch.resp.bits.fault := outside

  // NRU (RSD UpdateNRUState): set the way's bit; when all would be set, keep only it.
  def nruUpdate(s: UInt, w: UInt): UInt = {
    val set = s | UIntToOH(w, ways)
    Mux(set.andR, UIntToOH(w, ways), set)
  }
  when(req.fire && !outside) {
    nru(rSet) := nruUpdate(nru(rSet), hitWay)
  }

  // ---- miss handling (RSD phases) ----
  io.mem.valid      := missReqV
  io.mem.bits.addr  := Cat(missTag, missSet, 0.U(offBits.W))
  io.mem.bits.write := false.B
  io.mem.bits.data  := 0.U

  val evictOh = { val s = nru(missSet); ((s | (s + 1.U)) ^ s)(ways - 1, 0) } // RSD DecideWayToEvictByNRUState
  switch(phase) {
    is(Phase.Read) {
      when(newMiss) {
        phase    := Phase.MissReq
        missReqV := true.B
        missSet  := setOf(ifAddr)
        missTag  := tagOf(ifAddr)
      }
    }
    is(Phase.MissReq) {
      when(io.mem.fire) {
        phase    := Phase.MissRecv
        missReqV := false.B
        serial   := io.memSerial
      }
    }
    is(Phase.MissRecv) {
      when(io.memResp.valid && io.memResp.bits.serial === serial) {
        phase := Phase.MissWrite
        for (w <- 0 until ways) {
          when(evictOh(w)) {
            arr(w)(missSet).valid := true.B
            arr(w)(missSet).tag   := missTag
            arr(w)(missSet).data  := io.memResp.bits.data
          }
        }
      }
    }
    is(Phase.MissWrite) {
      phase := Phase.Read
    }
  }
}
