// SPDX-License-Identifier: MIT
package ooo.frontend

import chisel3._
import chisel3.simulator.scalatest.ChiselSim
import ooo.common.LineMemPort
import ooo.config.CoreConfig
import ooo.mem.MainMemory
import org.scalatest.flatspec.AnyFlatSpec

class ICacheHarness(image: Seq[Int])(implicit c: CoreConfig) extends Module {
  val io     = IO(Flipped(new LineMemPort(c.icacheLineBytes, c.fetchMaxLines, c.icacheWays)))
  val memory = Module(new MainMemory(1 << 14, 0, image))
  val icache = Module(new ICache(memory.serialBits, _ => true.B))
  io <> icache.io.fetch
  // the test asks for one address at a time: it is the only early address
  for ((e, j) <- icache.io.fetch.early.zipWithIndex) {
    e.valid := (j == 0).B
    e.bits  := io.req.bits.addr
  }
  memory.io.req <> icache.io.mem
  icache.io.memSerial := memory.io.nextSerial
  icache.io.memResp   := memory.io.resp
  icache.io.flush.req     := false.B
  icache.io.flush.allDone := false.B
  memory.io.init.valid    := false.B
  memory.io.init.bits     := 0.U.asTypeOf(memory.io.init.bits)
  val ready = IO(Output(Bool())) // the sets have been made invalid after reset
  ready := icache.io.flush.reqAck
}

/** RSD's I$ (`ICache.sv`) on RSD's main memory timing: miss cost and NRU replacement. */
class ICacheSpec extends AnyFlatSpec with ChiselSim {
  implicit val c: CoreConfig = ooo.TestConfig.base
  // each 8-byte line holds its own address in both words
  private val image = (0 until (1 << 14) by 4).flatMap(a => (0 until 4).map(b => ((a & ~7) >> (8 * b)) & 0xff))
  private val way   = c.icacheBytes / c.icacheWays // addresses this far apart share a set

  "ICache" should "take a line in 10 cycles on a miss and at once on a hit, and evict the not recently used way" in {
    simulate(new ICacheHarness(image)) { dut =>
      // after reset the cache makes one set a cycle invalid before it takes a request
      dut.reset.poke(true.B); dut.clock.step(); dut.reset.poke(false.B)
      while (!dut.ready.peek().litToBoolean) dut.clock.step()
      /** Ask for `addr` until a request for it hits (found in the cycle after it is taken, D-120); the cycles before. */
      def fetch(addr: Int): Int = {
        dut.io.req.valid.poke(true.B)
        dut.io.req.bits.addr.poke(addr.U)
        var n    = 0
        var done = false
        while (!done) {
          while (!dut.io.req.ready.peek().litToBoolean) {
            dut.clock.step(); n += 1
            assert(n < 100, s"0x$addr%x never taken")
          }
          assert(dut.io.resp.valid.peek().litToBoolean)
          dut.clock.step()
          if (dut.io.hit.peek().litToBoolean) done = true else n += 1
        }
        assert(dut.io.resp.bits.data.peek().litValue == ((BigInt(addr & ~7) << 32) | (addr & ~7)), s"data of 0x$addr%x")
        dut.io.req.valid.poke(false.B)
        n
      }
      val a = 0x100; val b = a + way; val cc = a + 2 * way
      assert(fetch(a) == 10, "cold miss: RSD's Fetch sees it, asks the memory, waits 7 cycles, writes, reads again")
      assert(fetch(a + 4) == 0, "same line")
      assert(fetch(b) == 10, "second way of the set")
      assert(fetch(b) == 0)
      assert(fetch(a) == 0)
      assert(fetch(cc) == 10, "third line of the set: evicts b, the way not used most recently")
      assert(fetch(a) == 0, "a stays")
      assert(fetch(b) == 10, "b was evicted")
    }
  }
}
