// SPDX-License-Identifier: MIT
package golden

import java.nio.file.{Files, Paths}

import scala.jdk.CollectionConverters._

import mycpu.common._
import mycpu.csrtrap.IssCsr

/** Compares the commits and traps of a run with Lab 3's golden model of T3 (`mycpu.common.Iss` with `IssCsr.T3`), record by
  * record and up to `commitWidth` a cycle: scripts/golden-cosim.sh. The log is that of `bench-sim +full +commits=...`:
  *
  *   C cycle pc inst rd rdValue isStore write addr bytes data      a commit
  *   T cycle pc inst nextPc cause tval                             a trap, which is no commit
  *
  * Checked of each commit: pc, instruction word, destination register and value, and address, size and data of a store;
  * of each trap: pc, instruction word, handler, `mcause` and `mtval`. The model computes everything itself except, as in Lab 3's
  * co-simulation, what the ISA and the program do not determine. For these it takes the core's value: device registers that
  * are inputs or counters, the counter CSRs, reads of `mip`, and when an interrupt is taken. `mcycle` is checked against the
  * cycles of the log: between two reads it must grow by as many cycles as passed between their commits, give or take `slack`.
  */
object GoldenCheck {
  private val slack = 8

  private case class Rec(cycle: Long, retire: IssRetire, isStore: Boolean) {
    def trap: Option[Trap] = retire.trap
  }

  private def hex(s: String): Long = java.lang.Long.parseLong(s, 16)

  private def parse(line: String): Option[Rec] = line.split(' ') match {
    case Array("C", cycle, pc, inst, rd, value, store, write, addr, bytes, data) =>
      val mem = Option.when(store == "1")(riscv.MemAccess(hex(addr), write == "1", bytes.toInt, hex(data) & ((1L << (8 * bytes.toInt)) - 1)))
      Some(Rec(cycle.toLong, IssRetire(hex(pc), hex(inst), 0, rd.toInt, hex(value), mem), store == "1"))
    case Array("T", cycle, pc, inst, next, cause, tval) =>
      Some(Rec(cycle.toLong, IssRetire(hex(pc), hex(inst), hex(next), trap = Some(Trap(hex(cause), hex(tval)))), false))
    case Array("X" | "D", _) => None // mispredictions
    case _                   => throw new IllegalArgumentException(s"not a line of the log: $line")
  }

  /** The values of the core's record that the model is about to repeat. */
  private class Sample extends IssSample {
    var now: Rec                        = _
    var lastCycle: Option[(Long, Long)] = None // mcycle's low half and the cycle of the commit that read it
    var problem: Option[String]         = None
    private def isCsr                   = (now.retire.inst & 0x7f) == 0x73 && (now.retire.inst >> 12 & 7) != 0

    def mip(modeled: Long): Long =
      if (now.trap.exists(_.interrupt)) 1L << now.trap.get.code
      else if (isCsr && (now.retire.inst >> 20) == 0x344 && now.retire.rd != 0) now.retire.rdValue
      else 0

    def csrRead(addr: Int, modeled: Long, op: Char, operand: Long): Long = {
      val writes = op == 'w' || operand != 0
      if (now.retire.rd != 0) {
        if (addr == 0xb00 || addr == 0xc00) {
          for ((v, c) <- lastCycle) {
            val grown = (now.retire.rdValue - v) & 0xffffffffL
            if ((grown - (now.cycle - c)).abs > slack) problem = Some(s"mcycle grew by $grown in ${now.cycle - c} cycles")
          }
          lastCycle = Option.when(!writes)((now.retire.rdValue, now.cycle))
        }
        now.retire.rdValue
      } else modeled
    }
    /** A write to `mcycle` or `mcountinhibit` ends the comparison with the read before it. */
    def after(r: IssRetire): Unit =
      if (r.csr.exists(c => Set(0xb00, 0xb80, 0x320).contains(c.addr))) lastCycle = None

    def load(addr: Long, bytes: Int, kind: ReadKind, modeled: Long): Long =
      if (now.retire.rd != 0) now.retire.rdValue & ((1L << (8 * bytes)) - 1) else modeled
    def wfiWait(enabled: Long, timer: Option[Long]): Long = 1
  }

  /** What differs between the core's record and the model's. */
  private def diff(core: Rec, model: IssRetire): Seq[String] = {
    val c = core.retire
    val m =
      if (core.trap.isDefined || model.trap.isDefined) model.copy(csr = None)
      else model.copy(nextPc = 0, csr = None, mem = model.mem.filter(_.write))
    IssRetire.diff(c, m)
  }

  /** The records compared, and the first difference if there is one. */
  def check(elf: String, log: String): (Long, Long, Option[String]) = {
    val sample = new Sample
    val model  = CoSim2.model(IssCsr.T3, MemMap.ramBytes, IssCsr.devices(1))(sample)
    model.load(Elf.read(Paths.get(elf), MemMap.ramBase, MemMap.ramBytes).image)
    val lines = Files.lines(Paths.get(log))
    var n, traps = 0L
    var last     = Vector.empty[String]
    try {
      val recs = lines.iterator().asScala.flatMap(parse)
      while (recs.hasNext) {
        val r = recs.next()
        if (model.exit.isEmpty) { // the core goes on for some cycles after the store to EXIT
          sample.now = r
          val m    = model.step()
          val what = diff(r, m) ++ sample.problem
          sample.after(m)
          n += 1
          traps += (if (r.trap.isDefined) 1 else 0)
          last = (last :+ s"  cycle ${r.cycle}: $m").takeRight(6)
          if (what.nonEmpty)
            return (n, traps, Some(s"record $n, cycle ${r.cycle}:\n  ${what.mkString("\n  ")}\nthe model's last records:\n${last.mkString("\n")}"))
        }
      }
    } finally lines.close()
    val end = if (model.exit.isDefined) None else Some(s"the log ends after $n records, before the program does")
    (n, traps, end)
  }

  def main(args: Array[String]): Unit = {
    var bad = 0
    for (Array(elf, log) <- args.grouped(2)) {
      val name                  = Paths.get(elf).getFileName.toString.stripSuffix(".elf")
      val (n, traps, different) = check(elf, log)
      println(different.fold(s"PASS $name: $n records, $traps of them traps, 0 differences")(d => s"FAIL $name: $d"))
      if (different.isDefined) bad += 1
    }
    sys.exit(if (bad == 0 && args.nonEmpty) 0 else 1)
  }
}
