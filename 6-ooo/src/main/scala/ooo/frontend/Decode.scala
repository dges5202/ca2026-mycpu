// SPDX-License-Identifier: MIT
package ooo.frontend

import chisel3._
import chisel3.util._
import ooo.common.{FetchedInst, MicroOp}
import ooo.config.CoreConfig
import ooo.csr.Trap

/** Combinational decode of one fetched word into a MicroOp (RV32IM + system). */
class Decode(implicit c: CoreConfig) extends Module {
  val io = IO(new Bundle {
    val in  = Input(Valid(new FetchedInst))
    val out = Output(new MicroOp)
  })

  val inst = io.in.bits.inst
  val pc   = io.in.bits.pc
  val opc  = inst(6, 0)
  val rd   = inst(11, 7)
  val funct3 = inst(14, 12)
  val rs1  = inst(19, 15)
  val rs2  = inst(24, 20)

  val isLui    = opc === "b0110111".U
  val isAuipc  = opc === "b0010111".U
  val isJal    = opc === "b1101111".U
  val isJalr   = opc === "b1100111".U
  val isBranch = opc === "b1100011".U
  val isLoad   = opc === "b0000011".U
  val isStore  = opc === "b0100011".U
  val isAluImm = opc === "b0010011".U
  val isAluReg = opc === "b0110011".U
  // RV32M: R-type OP with funct7 = 0000001. funct3[2]=1 means div/rem.
  val isMulDiv = isAluReg && inst(31, 25) === "b0000001".U
  val isSystem = opc === "b1110011".U
  val isFence  = opc === "b0001111".U

  // SYSTEM subtypes (D-075)
  val isCsr    = isSystem && funct3 =/= 0.U && funct3 =/= 4.U
  val isPriv   = isSystem && funct3 === 0.U
  val isEcall  = isPriv && inst(31, 20) === 0.U && rd === 0.U && rs1 === 0.U
  val isEbreak = isPriv && inst(31, 20) === 1.U && rd === 0.U && rs1 === 0.U
  val isMret   = isPriv && inst(31, 20) === "h302".U && rd === 0.U && rs1 === 0.U
  val isWfi    = isPriv && inst(31, 20) === "h105".U && rd === 0.U && rs1 === 0.U

  val csrImm = isCsr && funct3(2) // csrrwi/si/ci
  // CSRRW always uses rs1; CSRRS/CSRRC with rs1=x0 are pure reads (no rs1 data)
  val csrUseRs1 = isCsr && !csrImm && (funct3(1, 0) === 1.U || rs1 =/= 0.U)

  val hasRd =
    isLui || isAuipc || isJal || isJalr || isLoad || isAluImm || isAluReg || (isCsr && rd =/= 0.U)
  val hasRs1 =
    isJalr || isBranch || isLoad || isStore || isAluImm || isAluReg || csrUseRs1
  val hasRs2 = isBranch || isStore || isAluReg

  val linkRd   = rd === 1.U || rd === 5.U
  val linkRs1  = rs1 === 1.U || rs1 === 5.U
  val isCall   = (isJal || isJalr) && linkRd
  val isReturn = isJalr && linkRs1 && rd === 0.U && !linkRd

  val jalImm = Cat(
    Fill(12, inst(31)),
    inst(19, 12),
    inst(20),
    inst(30, 21),
    0.U(1.W)
  ).asSInt.asUInt

  // Legal words, by the rules of the golden model (bootcamp `Rv32i.decode`, `AsmX.decodeExt`): RV32IM,
  // Zicsr, fence, fence.i, ecall, ebreak, mret, wfi. Any other word raises an illegal-instruction exception.
  val funct7 = inst(31, 25)
  val legal =
    isLui || isAuipc || isJal ||
      (isJalr && funct3 === 0.U) ||
      (isBranch && funct3 =/= 2.U && funct3 =/= 3.U) ||
      (isLoad && (funct3 <= 2.U || funct3 === 4.U || funct3 === 5.U)) ||
      (isStore && funct3 <= 2.U) ||
      (isAluImm && Mux(funct3 === 1.U, funct7 === 0.U, Mux(funct3 === 5.U, funct7 === 0.U || funct7 === "h20".U, true.B))) ||
      (isAluReg && (funct7 === 0.U || funct7 === 1.U || (funct7 === "h20".U && (funct3 === 0.U || funct3 === 5.U)))) ||
      (isFence && funct3 <= 1.U) ||
      isCsr || isEcall || isEbreak || isMret || isWfi
  val illegal = !legal

  val decodeExn = isEcall || isEbreak || illegal
  val decodeCause = MuxCase(Trap.EcallM.U(5.W), Seq(illegal -> Trap.Illegal.U(5.W), isEbreak -> Trap.Breakpoint.U(5.W)))

  val out = Wire(new MicroOp)
  out := 0.U.asTypeOf(new MicroOp)
  out.valid     := io.in.valid
  out.pc        := pc
  out.inst      := inst
  out.fault     := io.in.bits.fault
  out.lrs1      := rs1
  out.lrs2      := rs2
  out.lrd       := Mux(hasRd && rd =/= 0.U && !decodeExn, rd, 0.U)
  out.hasRs1    := hasRs1
  out.hasRs2    := hasRs2
  out.hasRd     := hasRd && rd =/= 0.U && !decodeExn && !io.in.bits.fault
  out.serialize := isCsr || isMret || isWfi || isFence || decodeExn
  out.exception := decodeExn || io.in.bits.fault
  out.cause     := Mux(io.in.bits.fault, Trap.InstAccessFault.U(5.W), Mux(decodeExn, decodeCause, 0.U))
  out.isBranch  := isBranch
  out.isJal     := isJal
  out.isJalr    := isJalr
  out.isCall    := isCall
  out.isReturn  := isReturn
  out.isCsr     := isCsr
  out.isMret    := isMret
  out.isWfi     := isWfi
  out.isFence   := isFence
  out.isComplex := isMulDiv
  out.isDivOp   := isMulDiv && inst(14)
  out.jalTarget := Mux(isJal, pc + jalImm, 0.U)
  out.devSerial := io.in.bits.serial
  io.out := out
}
