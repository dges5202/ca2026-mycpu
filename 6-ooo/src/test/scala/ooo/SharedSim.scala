// SPDX-License-Identifier: MIT
package ooo

import chisel3._
import chisel3.simulator.PeekPokeAPI._
import chisel3.simulator.scalatest.ChiselSim
import org.scalatest.flatspec.AnyFlatSpec

import scala.collection.mutable.{ArrayBuffer, LinkedHashMap}
import scala.util.{Failure, Success, Try}

/** D-095 (D-094's way): the tests of one spec share compiled models.
  *
  * A spec registers a body per test with `shared(key, variant) { (dut, note) => ... }` in its class body, and
  * the test itself is `... in report(key)`. The first test that runs builds each variant's model once
  * (`sharedModel(variant)`) and runs its bodies on it, in order; each test then shows its own `note` lines
  * and fails with its own error. A body must reset the model and load its program itself
  * (`SharedSim.loadCore`).
  */
trait SharedSim[T <: Module] { self: AnyFlatSpec with ChiselSim =>

  /** The model that the bodies of `variant` run on. */
  protected def sharedModel(variant: Int): T

  private val bodies = LinkedHashMap.empty[String, (Int, (T, ArrayBuffer[String]) => Unit)]

  /** Registers the body of test `key`; `note` collects its `info` lines. */
  protected def shared(key: String, variant: Int = 0)(body: (T, ArrayBuffer[String]) => Unit): Unit = {
    require(!bodies.contains(key), s"two bodies named $key")
    bodies(key) = (variant, body)
  }

  private lazy val results: Map[String, (Seq[String], Try[Unit])] = {
    val out = LinkedHashMap.empty[String, (Seq[String], Try[Unit])]
    for (v <- bodies.values.map(_._1).toSeq.distinct) {
      val mine = bodies.filter(_._2._1 == v)
      val run = Try {
        simulate(sharedModel(v)) { dut =>
          for ((k, (_, b)) <- mine) {
            val note = ArrayBuffer.empty[String]
            val r    = Try(b(dut, note))
            out(k) = (note.toSeq, r)
          }
        }
      }
      // if the simulation itself stopped (e.g. a hardware assertion), the bodies after it did not run
      for (k <- mine.keys if !out.contains(k))
        out(k) = (Seq.empty, Failure(run.failed.getOrElse(new Exception("not run"))))
    }
    out.toMap
  }

  /** The test of `key`: its `note` lines as `info`, then its result. */
  protected def report(key: String): Unit = {
    val (note, r) = results(key)
    note.foreach(info(_))
    r match {
      case Success(_) => ()
      case Failure(e) => throw e
    }
  }
}

object SharedSim {

  /** Resets `dut` (a `Core` built with `memImage`) and writes `words` (32-bit, from `base`) into its
    * instruction memory, then `data` (bytes from `dataBase`) into its data memory (with one main memory,
    * both into it, the data after), 8 bytes a cycle with the core not active; the rest is 0 after the
    * reset. Then waits until the core has set its tables after the reset. Leaves the core active.
    */
  def loadCore(dut: Core, base: BigInt, words: Seq[BigInt], dataBase: BigInt = 0, data: Seq[Int] = Seq.empty): Unit = {
    dut.io.active.poke(false.B)
    dut.io.memInit.valid.poke(false.B)
    dut.reset.poke(true.B)
    dut.clock.step()
    dut.reset.poke(false.B)
    def write(addr: BigInt, v: BigInt, toData: Boolean): Unit = {
      dut.io.memInit.valid.poke(true.B)
      dut.io.memInit.bits.addr.poke(addr.U)
      dut.io.memInit.bits.data.poke(v.U)
      dut.io.memInit.bits.dataSide.poke(toData.B)
      dut.clock.step()
    }
    require(base % 8 == 0 && dataBase % 8 == 0)
    for (e <- 0 until (words.length + 1) / 2) {
      val lo = words(2 * e) & 0xffffffffL
      val hi = words.lift(2 * e + 1).getOrElse(BigInt(0)) & 0xffffffffL
      write(base + 8 * e, hi << 32 | lo, toData = false)
    }
    for (e <- 0 until (data.length + 7) / 8) {
      val v = (0 until 8).map(b => BigInt(data.lift(8 * e + b).getOrElse(0) & 0xff) << (8 * b)).sum
      if (v != 0) write(dataBase + 8 * e, v, toData = true)
    }
    dut.io.memInit.valid.poke(false.B)
    while (!dut.io.ready.peek().litToBoolean) dut.clock.step()
    dut.io.active.poke(true.B)
  }
}
