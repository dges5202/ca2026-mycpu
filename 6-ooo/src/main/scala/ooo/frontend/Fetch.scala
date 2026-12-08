// SPDX-License-Identifier: MIT
package ooo.frontend

import chisel3._
import chisel3.util._
import ooo.common.{FetchedInst, MemPort, Redirect}
import ooo.config.CoreConfig

/** Sequential fetch (M2 first half): no BP yet; PC += 4 each accepted request.
  *
  * Ideas from Lab T4 Fetch (redirect drop of in-flight responses, depth bound) rewritten for
  * OoO packages. Multi-issue width is assembled downstream from a word stream for now; this
  * module issues one word request per cycle (I$ line packing comes with the real cache).
  */
class Fetch(implicit c: CoreConfig) extends Module {
  val depth = 4
  val io = IO(new Bundle {
    val imem     = new MemPort
    val active   = Input(Bool())
    val redirect = Input(new Redirect)
    val deq      = Decoupled(new FetchedInst)
  })

  val countBits   = log2Ceil(depth + 1)
  val queue       = Module(new Queue(new FetchedInst, depth, hasFlush = true))
  val pc          = RegInit(c.resetPc.U(32.W))
  val outstanding = RegInit(0.U(countBits.W))
  val dropping    = RegInit(0.U(countBits.W))

  val req  = io.imem.req
  val resp = io.imem.resp

  req.bits.addr  := pc
  req.bits.wdata := 0.U
  req.bits.wstrb := 0.U

  val flush     = io.redirect.valid
  val inFlight  = outstanding + req.fire.asUInt - resp.valid.asUInt
  val keep      = resp.valid && !flush && dropping === 0.U

  req.valid := io.active && (outstanding + queue.io.count) < depth.U

  when(flush) {
    pc          := io.redirect.target
    outstanding := inFlight
    dropping    := inFlight
  }.otherwise {
    when(req.fire) {
      pc := pc + 4.U
    }
    when(resp.valid && dropping =/= 0.U) {
      dropping := dropping - 1.U
    }
    when(req.fire || resp.valid) {
      outstanding := inFlight
    }
  }

  queue.io.enq.valid      := keep
  queue.io.enq.bits.pc    := pc // overwritten below with expected-pc style tracking
  queue.io.enq.bits.inst  := resp.bits.rdata
  queue.io.enq.bits.fault := resp.bits.fault
  queue.io.flush.get      := flush

  // Track PC of next kept response (same idea as T4 expected_pc).
  val expectedPc = RegInit(c.resetPc.U(32.W))
  when(flush) {
    expectedPc := io.redirect.target
  }.elsewhen(keep) {
    expectedPc := expectedPc + 4.U
  }
  queue.io.enq.bits.pc := expectedPc

  io.deq <> queue.io.deq
}
