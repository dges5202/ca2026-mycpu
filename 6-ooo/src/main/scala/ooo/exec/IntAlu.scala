// SPDX-License-Identifier: MIT
package ooo.exec

import chisel3._
import chisel3.util._

class IntAluOut extends Bundle {
  val rdVal      = UInt(32.W)
  val isCtrl     = Bool()
  val taken      = Bool()
  val target     = UInt(32.W)
  val mispredict = Bool()
}

/** Combinational RV32I integer + branch + JAL/JALR ALU. */
class IntAlu extends Module {
  val io = IO(new Bundle {
    val pc         = Input(UInt(32.W))
    val inst       = Input(UInt(32.W))
    val rs1Val     = Input(UInt(32.W))
    val rs2Val     = Input(UInt(32.W))
    val predTaken  = Input(Bool())
    val predTarget = Input(UInt(32.W))
    val out        = Output(new IntAluOut)
  })

  val inst   = io.inst
  val opc    = inst(6, 0)
  val funct3 = inst(14, 12)
  val funct7 = inst(31, 25)
  val rs1    = io.rs1Val
  val rs2    = io.rs2Val

  // Immediates
  val immI = Cat(Fill(20, inst(31)), inst(31, 20))
  val immU = Cat(inst(31, 12), 0.U(12.W))
  val immB = Cat(Fill(20, inst(31)), inst(7), inst(30, 25), inst(11, 8), 0.U(1.W))
  val immJ = Cat(Fill(12, inst(31)), inst(19, 12), inst(20), inst(30, 21), 0.U(1.W))

  val isLui    = opc === "b0110111".U
  val isAuipc  = opc === "b0010111".U
  val isJal    = opc === "b1101111".U
  val isJalr   = opc === "b1100111".U
  val isBranch = opc === "b1100011".U
  val isAluImm = opc === "b0010011".U
  val isAluReg = opc === "b0110011".U

  val aluB  = Mux(isAluImm, immI, rs2)
  val shamt = aluB(4, 0)
  val isSub = isAluReg && funct7(5)
  val isSra = funct7(5)

  val aluRes = MuxLookup(funct3, 0.U(32.W))(
    Seq(
      "b000".U -> Mux(isSub, rs1 - aluB, rs1 + aluB),
      "b001".U -> (rs1 << shamt)(31, 0),
      "b010".U -> (rs1.asSInt < aluB.asSInt).asUInt,
      "b011".U -> (rs1 < aluB).asUInt,
      "b100".U -> (rs1 ^ aluB),
      "b101".U -> Mux(isSra, (rs1.asSInt >> shamt).asUInt, rs1 >> shamt),
      "b110".U -> (rs1 | aluB),
      "b111".U -> (rs1 & aluB)
    )
  )

  val brTaken = MuxLookup(funct3, false.B)(
    Seq(
      "b000".U -> (rs1 === rs2),                // BEQ
      "b001".U -> (rs1 =/= rs2),                // BNE
      "b100".U -> (rs1.asSInt < rs2.asSInt),    // BLT
      "b101".U -> (rs1.asSInt >= rs2.asSInt),   // BGE
      "b110".U -> (rs1 < rs2),                  // BLTU
      "b111".U -> (rs1 >= rs2)                  // BGEU
    )
  )

  val pc4        = io.pc + 4.U
  val jalTarget  = io.pc + immJ
  val jalrTarget = (rs1 + immI) & ~1.U(32.W)
  val brTarget   = io.pc + immB

  val isCtrl = isBranch || isJal || isJalr
  val taken  = isJal || isJalr || (isBranch && brTaken)
  val target = MuxCase(
    pc4,
    Seq(
      isJal                 -> jalTarget,
      isJalr                -> jalrTarget,
      (isBranch && brTaken) -> brTarget
    )
  )

  val rdVal = MuxCase(
    aluRes,
    Seq(
      isLui              -> immU,
      isAuipc            -> (io.pc + immU),
      (isJal || isJalr)  -> pc4
    )
  )

  val wrongDir    = taken =/= io.predTaken
  val wrongTarget = taken && (target =/= io.predTarget)
  val mispredict  = isCtrl && (wrongDir || wrongTarget)

  io.out.rdVal      := rdVal
  io.out.isCtrl     := isCtrl
  io.out.taken      := taken
  io.out.target     := target
  io.out.mispredict := mispredict
}
