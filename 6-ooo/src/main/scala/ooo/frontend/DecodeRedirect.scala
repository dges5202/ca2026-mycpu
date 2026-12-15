// SPDX-License-Identifier: MIT
package ooo.frontend

import chisel3._
import chisel3.util._
import ooo.common.{MicroOp, Redirect}
import ooo.config.CoreConfig

/** RSD-matched decode corrections: jal target, target of a predicted-taken branch, return via RAS, false BTB hit.
  *
  * The corrected slot leaves with the new prediction (RSD `brPredOut`); otherwise execute would compare
  * the result with the old one and recover a second time.
  */
class DecodeRedirect(implicit c: CoreConfig) extends Module {
  val io = IO(new Bundle {
    val in       = Input(Vec(c.renameWidth, new MicroOp))
    val fire     = Input(Bool()) // group accepted this cycle
    val rasPeek  = Input(UInt(32.W))
    val out      = Output(Vec(c.renameWidth, new MicroOp)) // `in` with the corrected prediction
    val redirect = Output(new Redirect)
    val kill     = Output(Vec(c.renameWidth, Bool())) // younger after redirecting slot
  })

  // An unpredicted jalr ends the sequential path: its target is only known at execute, so every
  // younger slot in the group is wrong-path (Fetch only kills after predicted-taken slots). Those
  // slots must neither redirect nor be renamed; EX recovers the jalr itself.
  val blocked = Wire(Vec(c.renameWidth, Bool()))
  blocked(0) := false.B
  for (i <- 1 until c.renameWidth) {
    blocked(i) := blocked(i - 1) || (io.in(i - 1).valid && io.in(i - 1).isJalr && !io.in(i - 1).predTaken)
  }

  val need = Wire(Vec(c.renameWidth, Bool()))
  val tgt  = Wire(Vec(c.renameWidth, UInt(32.W)))
  for (i <- 0 until c.renameWidth) {
    val u = io.in(i)
    val falseHit = u.valid && u.predValid && u.predTaken &&
      !u.isBranch && !u.isJal && !u.isJalr && !u.isReturn
    val jalMiss = u.valid && u.isJal &&
      (!u.predTaken || u.predTarget =/= u.jalTarget)
    // RSD DecodedBranchResolver: a branch predicted taken is checked against its PC-relative target
    val brTarget = u.pc + Cat(Fill(19, u.inst(31)), u.inst(31), u.inst(7), u.inst(30, 25), u.inst(11, 8), 0.U(1.W))
    val brMiss   = u.valid && u.isBranch && u.predTaken && u.predTarget =/= brTarget
    val retMiss = u.valid && u.isReturn &&
      (!u.predTaken || u.predTarget =/= io.rasPeek)
    need(i) := (falseHit || jalMiss || brMiss || retMiss) && !blocked(i)
    tgt(i) := MuxCase(
      io.rasPeek,
      Seq(
        falseHit -> (u.pc + 4.U),
        u.isJal  -> u.jalTarget,
        brMiss   -> brTarget,
        retMiss  -> io.rasPeek
      )
    )
  }

  val first = PriorityEncoder(need.asUInt)
  val any   = need.asUInt.orR
  io.redirect.valid  := io.fire && any
  io.redirect.target := Mux1H(UIntToOH(first, c.renameWidth), tgt)

  for (i <- 0 until c.renameWidth) {
    io.kill(i) := (any && (i.U > first)) || blocked(i)
    io.out(i)  := io.in(i)
    when(any && i.U === first) {
      io.out(i).predTaken  := true.B
      io.out(i).predTarget := tgt(i)
    }
  }
}
