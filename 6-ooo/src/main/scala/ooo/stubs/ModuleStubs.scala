// SPDX-License-Identifier: MIT
package ooo.stubs

import chisel3._
import ooo.config.CoreConfig

/** Empty Module shells for stages not yet implemented (M3+). */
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
