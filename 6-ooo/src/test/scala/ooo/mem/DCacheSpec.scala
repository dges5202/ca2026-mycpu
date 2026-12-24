// SPDX-License-Identifier: MIT
package ooo.mem

import chisel3._
import chisel3.simulator.scalatest.ChiselSim
import ooo.config.CoreConfig
import org.scalatest.flatspec.AnyFlatSpec

class DCacheHarness(image: Seq[Int])(implicit c: CoreConfig) extends Module {
  val memory = Module(new MainMemory(1 << 14, 0, image))
  val dcache = Module(new DCache(memory.serialBits))
  val io = IO(new Bundle {
    val load  = new DCacheLoadPort(dcache.idBits, dcache.nMshr)
    val store = new DCacheStorePort
    val memWrites = Output(UInt(32.W)) // writes the memory took
    val flush     = new CacheFlushPort
  })
  io.flush <> dcache.io.flush
  memory.io.init.valid := false.B
  memory.io.init.bits  := 0.U.asTypeOf(memory.io.init.bits)
  io.load <> dcache.io.load
  io.store <> dcache.io.store
  memory.io.req <> dcache.io.mem
  dcache.io.memSerial    := memory.io.nextSerial
  dcache.io.memWSerial   := memory.io.nextWriteSerial
  dcache.io.memResp      := memory.io.resp
  dcache.io.memWriteDone := memory.io.writeDone
  dcache.io.flushTag.valid := false.B
  dcache.io.flushTag.bits  := 0.U
  val w = RegInit(0.U(32.W))
  when(memory.io.req.fire && memory.io.req.bits.write)(w := w + 1.U)
  io.memWrites := w
}

/** RSD's D$ (`DCache.sv`) on RSD's main memory timing: miss handling, store merge, write-back of dirty
  * victims, tree-LRU, MSHRs. The load port is driven as `Lsq` does: ask, and on a miss wait for the MSHR. */
class DCacheSpec extends AnyFlatSpec with ChiselSim {
  implicit val c: CoreConfig = ooo.TestConfig.base
  // each byte holds the low byte of its address's word index
  private val image = (0 until (1 << 14)).map(a => (a >> 2) & 0xff)
  private val way   = c.dcacheBytes / c.dcacheWays // addresses this far apart share a set
  private def word(a: Int): BigInt = { val b = (a >> 2) & 0xff; BigInt(b) * 0x01010101L }

  "DCache" should "fill on a load miss, merge a store miss, write back a dirty victim and evict the LRU way" in {
    simulate(new DCacheHarness(image)) { dut =>
      // after reset the cache makes one set a cycle invalid before it takes a request
      dut.reset.poke(true.B); dut.clock.step(); dut.reset.poke(false.B)
      while (!dut.io.flush.reqAck.peek().litToBoolean) dut.clock.step()
      dut.io.load.req.valid.poke(false.B)
      dut.io.load.release.valid.poke(false.B)
      dut.io.store.req.valid.poke(false.B)
      dut.io.flush.req.poke(false.B)
      dut.io.flush.allDone.poke(false.B)
      def line(): BigInt = dut.io.load.data.peek().litValue

      /** Load `a` as Lsq does; the cycles until it got data, and the 32-bit word. */
      def load(a: Int): (Int, BigInt) = {
        var n = 0; var own = -1; var res: Option[BigInt] = None
        while (res.isEmpty) {
          val waiting = own >= 0 && dut.io.load.mshrValid(own).peek().litToBoolean &&
            !dut.io.load.mshrHasLine(own).peek().litToBoolean
          dut.io.load.req.valid.poke((!waiting).B)
          dut.io.load.req.bits.addr.poke(a.U)
          dut.io.load.req.bits.robTag.poke(0.U)
          val hit = !waiting && dut.io.load.hit.peek().litToBoolean
          if (hit) {
            if (own >= 0) { dut.io.load.release.valid.poke(true.B); dut.io.load.release.bits.poke(own.U) }
          } else if (!waiting && dut.io.load.alloc.peek().litToBoolean) own = dut.io.load.allocId.peek().litValue.toInt
          dut.clock.step(); n += 1
          if (hit) res = Some((line() >> (8 * (a & 7))) & 0xffffffffL) // in the cycle after the hit
          dut.io.load.req.valid.poke(false.B); dut.io.load.release.valid.poke(false.B)
          assert(n < 200, f"load 0x$a%x never got data")
        }
        dut.clock.step(4) // the MSHR is freed
        (n - 1, res.get)
      }
      def store(a: Int, v: Int): Int = {
        // the tags are read a cycle early, at the address Lsq gives for the next cycle
        dut.io.store.early.next.foreach(_.poke(a.U)); dut.io.store.early.pick0.poke(true.B)
        dut.clock.step()
        dut.io.store.req.valid.poke(true.B)
        dut.io.store.req.bits.addr.poke(a.U)
        dut.io.store.req.bits.data.poke((BigInt(v) << (8 * (a & 7))).U)
        dut.io.store.req.bits.mask.poke((0xf << (a & 7)).U)
        var n = 0
        while (!dut.io.store.done.peek().litToBoolean) { dut.clock.step(); n += 1; assert(n < 200) }
        dut.clock.step()
        dut.io.store.req.valid.poke(false.B)
        dut.clock.step(2)
        n
      }

      val a = 0x100; val b = a + way; val cc = a + 2 * way
      val (m1, d1) = load(a)
      assert(d1 == word(a))
      info(s"load miss: data $m1 cycles after the first ask")
      assert(m1 == 16, "MSHR: victim read 3 cycles, memory 1 + 7, has the line; the load asks 4 cycles later (D-093)")
      assert(load(a + 4) == (0, word(a + 4)), "hit")
      assert(store(b, 0x11223344) > 0, "store miss: MSHR merges")
      assert(load(b) == (0, BigInt(0x11223344)), "the merged line is in the cache")
      assert(load(a)._1 == 0, "a used last: b is the LRU way")
      val w0 = dut.io.memWrites.peek().litValue
      val (m3, d3) = load(cc)
      assert(d3 == word(cc))
      assert(dut.io.memWrites.peek().litValue == w0 + 1, "the dirty victim b was written back")
      info(s"load miss with a dirty victim: $m3 cycles")
      assert(load(a)._1 == 0, "a stays")
      val (m4, d4) = load(b)
      assert(m4 > 0 && d4 == BigInt(0x11223344), "b comes back from memory with the store")

      // fence.i flush: the dirty line is written back and every line leaves the cache
      assert(store(a, 0x55667788) == 0, "store hit: a is dirty")
      val w1 = dut.io.memWrites.peek().litValue
      assert(dut.io.flush.reqAck.peek().litToBoolean, "no MSHR busy: the flush can start")
      dut.io.flush.req.poke(true.B)
      dut.clock.step()
      dut.io.flush.req.poke(false.B)
      var f = 1
      while (!dut.io.flush.complete.peek().litToBoolean) { dut.clock.step(); f += 1; assert(f < 5000) }
      info(s"flush of ${c.dcacheBytes / c.dcacheLineBytes} lines, one dirty: $f cycles")
      assert(dut.io.memWrites.peek().litValue == w1 + 1, "only the dirty line a was written back")
      assert(!dut.io.flush.reqAck.peek().litToBoolean)
      dut.io.flush.allDone.poke(true.B)
      dut.clock.step()
      dut.io.flush.allDone.poke(false.B)
      assert(dut.io.flush.reqAck.peek().litToBoolean && !dut.io.flush.complete.peek().litToBoolean)
      val (m5, d5) = load(a)
      assert(m5 > 0 && d5 == BigInt(0x55667788), "a misses and comes back from memory with the store")
    }
  }

  it should "not hit a set while an MSHR holds it, and give the line to a second load from the MSHR" in {
    simulate(new DCacheHarness(image)) { dut =>
      // after reset the cache makes one set a cycle invalid before it takes a request
      dut.reset.poke(true.B); dut.clock.step(); dut.reset.poke(false.B)
      while (!dut.io.flush.reqAck.peek().litToBoolean) dut.clock.step()
      dut.io.load.release.valid.poke(false.B)
      dut.io.store.req.valid.poke(false.B)
      dut.io.load.req.valid.poke(true.B)
      dut.io.load.req.bits.robTag.poke(0.U)
      dut.io.load.req.bits.addr.poke(0x200.U)
      assert(dut.io.load.alloc.peek().litToBoolean)
      dut.clock.step()
      dut.io.load.req.bits.addr.poke(0x204.U) // same line, MSHR still reading
      assert(!dut.io.load.hit.peek().litToBoolean && dut.io.load.conflict.peek().litToBoolean)
      assert(dut.io.load.conflictSameLine.peek().litToBoolean)
      dut.io.load.req.bits.addr.poke((0x200 + way).U) // same set, other line
      assert(!dut.io.load.alloc.peek().litToBoolean && dut.io.load.conflict.peek().litToBoolean)
      assert(!dut.io.load.conflictSameLine.peek().litToBoolean)
      dut.io.load.req.bits.addr.poke(0x308.U) // other set: second MSHR
      assert(dut.io.load.alloc.peek().litToBoolean)
      dut.clock.step()
      dut.io.load.req.bits.addr.poke(0x410.U) // third miss: both MSHRs taken
      assert(dut.io.load.full.peek().litToBoolean && !dut.io.load.alloc.peek().litToBoolean)
      dut.io.load.req.valid.poke(false.B)
      var n = 0
      while (!dut.io.load.mshrHasLine(0).peek().litToBoolean) { dut.clock.step(); n += 1; assert(n < 50) }
      dut.io.load.req.valid.poke(true.B)
      dut.io.load.req.bits.addr.poke(0x204.U)
      assert(dut.io.load.hit.peek().litToBoolean, "a load of the same line takes it from the MSHR")
      dut.clock.step()
      assert(((dut.io.load.data.peek().litValue >> 32) & 0xffffffffL) == word(0x204))
    }
  }
}
