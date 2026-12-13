// SPDX-License-Identifier: MIT
package ooo.exec

import chisel3._
import chisel3.util._
import ooo.common.AgeTag
import ooo.config.CoreConfig

class MulReq(implicit c: CoreConfig) extends Bundle {
  val robTag = UInt(c.robTagBits.W)
  val prd    = UInt(c.prfIdxBits.W)
  val hasRd  = Bool()
  val op     = UInt(2.W) // funct3[1:0]: 0=MUL 1=MULH 2=MULHSU 3=MULHU
  val a      = UInt(32.W)
  val b      = UInt(32.W)
}

class MulResp(implicit c: CoreConfig) extends Bundle {
  val robTag = UInt(c.robTagBits.W)
  val prd    = UInt(c.prfIdxBits.W)
  val hasRd  = Bool()
  val data   = UInt(32.W)
}

/** Pipelined RV32M multiplier, 3 stages (D-013): operands -> 64-bit product -> selected half.
  * Fully pipelined (1 op/cycle). Latency: result visible 3 cycles after the issue cycle.
  * Ops younger than `flushTag` are killed at every stage.
  */
class MulUnit(implicit c: CoreConfig) extends Module {
  require(c.mulStages == 3, "MulUnit is built as a 3-stage pipeline (D-013)")
  val io = IO(new Bundle {
    val in       = Input(Valid(new MulReq))
    val flushTag = Input(Valid(UInt(c.robTagBits.W)))
    /** Kill exactly this op (load-miss suspect, D-078); others in flight are kept. */
    val killTag  = Input(Valid(UInt(c.robTagBits.W)))
    val out      = Output(Valid(new MulResp))
  })

  def killed(valid: Bool, tag: UInt): Bool =
    valid && ((io.flushTag.valid && AgeTag.isOlder(io.flushTag.bits, tag, c.robTagBits)) ||
      (io.killTag.valid && io.killTag.bits === tag))

  // Stage 1 registers: 33-bit sign/zero-extended operands + op
  val s1Valid = RegInit(false.B)
  val s1      = Reg(new MulReq)
  val s1A     = Reg(UInt(33.W))
  val s1B     = Reg(UInt(33.W))

  // Stage 2 registers: 64-bit product
  val s2Valid = RegInit(false.B)
  val s2      = Reg(new MulReq)
  val s2Prod  = Reg(UInt(64.W))
  val s2Op    = Reg(UInt(2.W))

  // Stage 3 output register
  val s3Valid = RegInit(false.B)
  val s3      = Reg(new MulResp)

  // Extension per op: MUL/MULH/MULHSU treat rs1 as signed; MULH/MUL treat rs2 as signed
  val signedA = io.in.bits.op =/= 3.U
  val signedB = io.in.bits.op === 0.U || io.in.bits.op === 1.U
  val a33     = Mux(signedA, Cat(io.in.bits.a(31), io.in.bits.a), Cat(0.U(1.W), io.in.bits.a))
  val b33     = Mux(signedB, Cat(io.in.bits.b(31), io.in.bits.b), Cat(0.U(1.W), io.in.bits.b))

  s1Valid := io.in.valid && !killed(io.in.valid, io.in.bits.robTag)
  s1      := io.in.bits
  s1A     := a33
  s1B     := b33

  val prod = (s1A.asSInt * s1B.asSInt)(63, 0)
  s2Valid := s1Valid && !killed(s1Valid, s1.robTag)
  s2      := s1
  s2Prod  := prod
  s2Op    := s1.op

  val half = Mux(s2Op === 0.U, s2Prod(31, 0), s2Prod(63, 32))
  s3Valid := s2Valid && !killed(s2Valid, s2.robTag)
  s3.robTag := s2.robTag
  s3.prd    := s2.prd
  s3.hasRd  := s2.hasRd
  s3.data   := half

  io.out.valid := s3Valid
  io.out.bits  := s3
}
