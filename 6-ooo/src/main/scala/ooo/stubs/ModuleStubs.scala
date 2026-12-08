// SPDX-License-Identifier: MIT
package ooo.stubs

import chisel3._
import chisel3.util._
import ooo.config.CoreConfig

/** Empty Module shells so M1 elaborates the hierarchy. Real ports arrive in M2+. */
class FrontendStub(implicit c: CoreConfig) extends Module {
  val io = IO(new Bundle {
    val redirect = Input(Bool())
    val fetchOk  = Output(Bool())
  })
  io.fetchOk := !io.redirect
}

class RenameStub(implicit c: CoreConfig) extends Module {
  val io = IO(new Bundle {
    val inValid  = Input(Vec(c.renameWidth, Bool()))
    val outValid = Output(Vec(c.renameWidth, Bool()))
  })
  io.outValid := io.inValid
}

class IssueQueueStub(implicit c: CoreConfig) extends Module {
  val io = IO(new Bundle {
    val dispatchFire = Input(Bool())
    val issueFire    = Output(Bool())
  })
  io.issueFire := io.dispatchFire
}

class RobStub(implicit c: CoreConfig) extends Module {
  val io = IO(new Bundle {
    val allocate = Input(Bool())
    val commit   = Output(Bool())
  })
  io.commit := io.allocate
}

class LsqStub(implicit c: CoreConfig) extends Module {
  val io = IO(new Bundle {
    val enq = Input(Bool())
    val deq = Output(Bool())
  })
  io.deq := io.enq
}

class ExecStub(implicit c: CoreConfig) extends Module {
  val io = IO(new Bundle {
    val issue = Input(Bool())
    val done  = Output(Bool())
  })
  io.done := RegNext(io.issue, false.B)
}
