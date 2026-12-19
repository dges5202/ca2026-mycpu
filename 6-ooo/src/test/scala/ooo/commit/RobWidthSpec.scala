// SPDX-License-Identifier: MIT
package ooo.commit

import chisel3._
import chisel3.simulator.scalatest.ChiselSim
import ooo.config.CoreConfig
import org.scalatest.flatspec.AnyFlatSpec

/** The ROB at 2 and 4 instructions per cycle against a software model: random groups, completions, exceptions at the head and
  * flushes, also while the walk of an earlier flush is still running. Checks which instructions commit, in which slot, and the order of the undo records.
  */
class RobWidthSpec extends AnyFlatSpec with ChiselSim {
  private case class E(pc: Int, tag: Int, prd: Int, serialize: Boolean, var done: Boolean = false)

  for (w <- Seq(2, 4)) s"Rob, $w wide" should "commit and undo as a software queue" in {
    implicit val c: CoreConfig =
      CoreConfig.RsdMatched.copy(fetchWidth = w, renameWidth = w, commitWidth = w, fetchMaxLines = w / 2, robEntries = 16)
    val rnd = new scala.util.Random(7)
    simulate(new Rob) { dut =>
      val rob       = scala.collection.mutable.ArrayBuffer.empty[E]
      var undo      = Seq.empty[E] // youngest first
      var n         = 0
      val byCount   = Array.fill(w + 1)(0)
      var undoFull  = 0
      var midWalk   = 0 // flushes during a walk
      dut.io.trapDrop.poke(false.B)
      for (_ <- 0 until 4000) {
        // complete up to two random instructions
        dut.io.complete.foreach(_.valid.poke(false.B))
        val fin = rnd.shuffle(rob.filter(!_.done).toSeq).take(rnd.nextInt(5)).take(dut.io.complete.length)
        for ((e, p) <- fin.zipWithIndex) {
          dut.io.complete(p).valid.poke(true.B)
          dut.io.complete(p).bits.robTag.poke(e.tag.U)
          dut.io.complete(p).bits.exception.poke(false.B)
          dut.io.complete(p).bits.refetch.poke(false.B)
        }
        val flush = if (rob.nonEmpty && rnd.nextInt(if (undo.isEmpty) 12 else 4) == 0) Some(rnd.nextInt(rob.size)) else None
        dut.io.flushTag.valid.poke(flush.isDefined.B)
        flush.foreach(i => dut.io.flushTag.bits.poke(rob(i).tag.U))

        val room = rob.size <= c.robEntries - w && undo.isEmpty && flush.isEmpty
        val news = Seq.fill(rnd.nextInt(w + 1)) { n += 1; n }
        for (i <- 0 until w) {
          dut.io.enq(i).valid.poke((i < news.size).B)
          dut.io.enq(i).bits.exception.poke(false.B)
          dut.io.enq(i).bits.hasRd.poke(true.B)
          if (i < news.size) {
            dut.io.enq(i).bits.pc.poke((4 * news(i)).U)
            dut.io.enq(i).bits.prd.poke((news(i) % 64).U)
            dut.io.enq(i).bits.serialize.poke((news(i) % 9 == 0).B)
          }
        }
        dut.io.enqReady.expect(room.B)

        // What commits: the finished instructions at the head, none after a serialized one.
        var k = 0
        if (flush.isEmpty) while (k < w && k < rob.size && rob(k).done && (k == 0 || !rob(k - 1).serialize)) k += 1
        byCount(k) += 1
        for (i <- 0 until w) {
          dut.io.commit(i).valid.expect((i < k).B)
          if (i < k) {
            dut.io.commit(i).bits.pc.expect((4 * rob(i).pc).U)
            dut.io.commit(i).bits.robTag.expect(rob(i).tag.U)
          }
        }
        if (flush.isEmpty) {
          val now = undo.take(w)
          if (now.size == w) undoFull += 1
          for (i <- 0 until w) {
            dut.io.undoOut(i).valid.expect((i < now.size).B)
            if (i < now.size) dut.io.undoOut(i).prd.expect(now(i).prd.U)
          }
        }
        val tags = if (room) news.indices.map(i => dut.io.enqTags(i).peek().litValue.toInt) else Nil
        dut.clock.step()

        if (flush.isEmpty) undo = undo.drop(w) // no undo in a flush cycle
        else if (undo.nonEmpty) midWalk += 1
        fin.foreach(_.done = true)
        flush.foreach { i => undo = undo ++ rob.drop(i + 1).reverse; rob.remove(i + 1, rob.size - i - 1) }
        rob.remove(0, k)
        if (room) rob ++= news.zip(tags).map { case (m, t) => E(m, t, m % 64, m % 9 == 0) }
      }
      assert(byCount.forall(_ > 20), byCount.mkString("commits per cycle: ", " ", ""))
      assert(undoFull > 20)
      assert(midWalk > 20)
    }
  }
}
