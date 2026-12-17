// SPDX-License-Identifier: MIT
package ooo.mem

import chisel3._
import chisel3.util._

/** One cache's side of a flush (RSD `CacheSystemIF`, `CacheFlushManager` modport). */
class CacheFlushPort extends Bundle {
  /** Start the flush (sent once, when both caches can take it). */
  val req = Input(Bool())
  /** The cache can start a flush now (RSD `icFlushReqAck` / `dcFlushReqAck`). */
  val reqAck = Output(Bool())
  /** The cache has flushed and waits for `allDone` (RSD `icFlushComplete` / `dcFlushComplete`). */
  val complete = Output(Bool())
  /** Both caches have flushed (RSD `flushComplete`): go back to normal. */
  val allDone = Input(Bool())
}

/** RSD's `CacheFlushManager`: flushes the I$ and the D$ for `fence.i`.
  *
  * `fence.i` asks (`req`) in EX; until `complete`, it goes to the replay queue, which issues it again once
  * `complete` holds (RSD `MemoryExecutionStage`, `ReplayQueue`). Phases as RSD: `Free`, `SendRequest`
  * (wait until both caches acknowledge, then start both), `Processing` (until both are done), `Waiting`
  * (`complete` holds until the `fence.i` asks again in EX).
  */
class CacheFlushManager extends Module {
  val io = IO(new Bundle {
    val req      = Input(Bool())
    val complete = Output(Bool())
    val ic       = Flipped(new CacheFlushPort)
    val dc       = Flipped(new CacheFlushPort)
  })

  object Ph extends ChiselEnum {
    val Free, SendRequest, Processing, Waiting = Value
  }
  val phase  = RegInit(Ph.Free)
  val icDone = RegInit(false.B)
  val dcDone = RegInit(false.B)

  val done = phase === Ph.Waiting
  io.complete   := done
  io.ic.allDone := done
  io.dc.allDone := done
  io.ic.req     := false.B
  io.dc.req     := false.B

  switch(phase) {
    is(Ph.Free) {
      when(io.req)(phase := Ph.SendRequest)
    }
    is(Ph.SendRequest) {
      when(io.ic.reqAck && io.dc.reqAck) {
        io.ic.req := true.B
        io.dc.req := true.B
        icDone    := false.B
        dcDone    := false.B
        phase     := Ph.Processing
      }
    }
    is(Ph.Processing) {
      val i = icDone || io.ic.complete
      val d = dcDone || io.dc.complete
      icDone := i
      dcDone := d
      when(i && d)(phase := Ph.Waiting)
    }
    is(Ph.Waiting) {
      when(io.req)(phase := Ph.Free)
    }
  }
}
