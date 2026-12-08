// SPDX-License-Identifier: MIT
package ooo.frontend

import chisel3._
import chisel3.util._
import ooo.common.{FetchedInst, MicroOp}
import ooo.config.CoreConfig

/** Combinational decode of one fetched word into a MicroOp (RV32I control; RV32M later). */
class Decode(implicit c: CoreConfig) extends Module {
  val io = IO(new Bundle {
    val in  = Input(Valid(new FetchedInst))
    val out = Output(new MicroOp)
  })

  val inst = io.in.bits.inst
  val opc  = inst(6, 0)
  val rd  = inst(11, 7)
  val rs1 = inst(19, 15)
  val rs2 = inst(24, 20)

  val isLui    = opc === "b0110111".U
  val isAuipc  = opc === "b0010111".U
  val isJal    = opc === "b1101111".U
  val isJalr   = opc === "b1100111".U
  val isBranch = opc === "b1100011".U
  val isLoad   = opc === "b0000011".U
  val isStore  = opc === "b0100011".U
  val isAluImm = opc === "b0010011".U
  val isAluReg = opc === "b0110011".U
  val isSystem = opc === "b1110011".U
  val isFence  = opc === "b0001111".U

  val hasRd  = isLui || isAuipc || isJal || isJalr || isLoad || isAluImm || isAluReg || isSystem
  val hasRs1 = isJalr || isBranch || isLoad || isStore || isAluImm || isAluReg || isSystem
  val hasRs2 = isBranch || isStore || isAluReg

  // Call/return heuristics (RSD-style): jal/jalr with rd=x1/x5 = call; jalr rs1=x1/x5 rd=0 = return
  val linkRd  = rd === 1.U || rd === 5.U
  val linkRs1 = rs1 === 1.U || rs1 === 5.U
  val isCall  = (isJal || isJalr) && linkRd
  val isReturn = isJalr && linkRs1 && rd === 0.U && !linkRd

  val out = Wire(new MicroOp)
  out := 0.U.asTypeOf(new MicroOp)
  out.valid     := io.in.valid
  out.pc        := io.in.bits.pc
  out.inst      := inst
  out.fault     := io.in.bits.fault
  out.lrs1      := rs1
  out.lrs2      := rs2
  out.lrd       := Mux(hasRd && rd =/= 0.U, rd, 0.U)
  out.hasRs1    := hasRs1
  out.hasRs2    := hasRs2
  out.hasRd     := hasRd && rd =/= 0.U
  out.serialize := isSystem || isFence
  out.isBranch  := isBranch
  out.isJal     := isJal
  out.isJalr    := isJalr
  out.isCall    := isCall
  out.isReturn  := isReturn
  io.out := out
}
