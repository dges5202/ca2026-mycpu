// SPDX-License-Identifier: MIT
package ooo.soc

import chisel3._
import chisel3.util._
import ooo.{CommitTrace, Core, TrapTrace}
import ooo.common.{RasSnapshot, UndoRecord}
import ooo.config.CoreConfig
import ooo.csr.{CoreEvents, CycleState}
import ooo.dev.{Clint, SimCtrl, Uart}

/** The core with T5's devices behind its device port (D-091): CLINT, UART and SimCtrl on a [[DevBus]].
  * The CLINT drives `msip`, `mtip` and `time`; SimCtrl's `MEIP` register and the UART's receive interrupt
  * drive `meip` (as Lab MyCPU T5's `Soc`); SimCtrl counts the instructions the core retires.
  *
  * @param memImage    (base, bytes): an empty main memory that the test bench fills through `io.memInit`
  *                    (D-094), as for a program's ELF
  * @param uartDivider clock cycles per UART bit
  * @param tickDivisor clock cycles per tick of the CLINT's `mtime`
  */
class CoreSystem(
    conf: CoreConfig = CoreConfig.RsdMatched,
    imemWords: Option[Seq[BigInt]] = None,
    dmemInit: Option[(BigInt, Seq[Int])] = None,
    memImage: Option[(BigInt, Int)] = None,
    uartDivider: Int = 4,
    tickDivisor: Int = 1
) extends Module {
  implicit val c: CoreConfig = conf
  val io = IO(new Bundle {
    val active      = Input(Bool())
    /** The core has set its tables after reset ([[Core]] `ready`). */
    val ready       = Output(Bool())
    val commitTrace = Output(Vec(c.commitWidth, Valid(new CommitTrace)))
    val trapTrace   = Output(Valid(new TrapTrace))
    /** Test visibility (M6): mispredict found at execute / redirect found at decode in this cycle. */
    val brMissExec   = Output(Bool())
    val brMissDecode = Output(Bool())
    val brDecodePc   = Output(UInt(32.W))
    val brDecodeKind = Output(UInt(2.W))
    val icMiss       = Output(Bool())
    val fetched      = Output(UInt(log2Ceil(conf.fetchWidth + 1).W))
    val dcMiss       = Output(Bool())
    val brMissExecPc = Output(UInt(32.W))
    /** `CoreEvents`, 4 bits each, event 0 in the lowest. */
    val events       = Output(UInt((4 * CoreEvents.count).W))
    val commitMisp   = Output(UInt(c.commitWidth.W))
    val cycleState   = Output(UInt((new CycleState).getWidth.W))
    val violationCount = Output(UInt(32.W))
    val exit        = Output(Valid(UInt(8.W)))
    val putc        = Output(Valid(UInt(8.W)))
    val mark        = Output(Bool())
    val txd         = Output(Bool())
    val rxd         = Input(Bool())
    val memInit     = Flipped(Valid(new ooo.mem.MemInit))
  })

  val core    = Module(new Core(conf, imemWords, dmemInit = dmemInit, memImage = memImage))
  val bus     = Module(new DevBus)
  val clint   = Module(new Clint(tickDivisor))
  val uart    = Module(new Uart(uartDivider))
  val simCtrl = Module(new SimCtrl)

  if (conf.devReqRegister) {
    bus.io.core.req <> Queue(core.io.dev.req, 1, pipe = true)
    core.io.dev.resp := bus.io.core.resp
  } else bus.io.core <> core.io.dev
  clint.io.port <> bus.io.clint
  uart.io.port <> bus.io.uart
  simCtrl.io.port <> bus.io.simCtrl

  core.io.hartId                          := 0.U
  core.io.active                          := io.active
  io.ready                                := core.io.ready
  core.io.redirect.valid                  := false.B
  core.io.redirect.target                 := 0.U
  core.io.stall                           := false.B
  core.io.msip                            := clint.io.msip
  core.io.mtip                            := clint.io.mtip
  // From a register: the UART's interrupt comes from its receive queue, a long way from the core's trap logic. It is a
  // level, and software clears it by reading the queue, so one cycle later changes nothing for a program.
  core.io.meip                            := RegNext(simCtrl.io.meip || uart.io.irq, false.B)
  core.io.time                            := clint.io.time
  core.io.memInit                         := io.memInit
  core.io.recoveryStart.valid             := false.B
  core.io.recoveryStart.bits.target       := 0.U
  core.io.recoveryStart.bits.gh           := 0.U
  core.io.recoveryStart.bits.ras          := 0.U.asTypeOf(new RasSnapshot)
  core.io.recoveryStart.bits.youngerCount := 0.U
  core.io.recoveryUndoIn.foreach(_ := 0.U.asTypeOf(new UndoRecord))
  simCtrl.io.retired := core.io.retireCount

  uart.io.rxd    := io.rxd
  io.txd         := uart.io.txd
  io.exit        := simCtrl.io.exit
  io.putc        := simCtrl.io.putc
  io.mark        := simCtrl.io.mark
  io.commitTrace := core.io.commitTrace
  io.trapTrace   := core.io.trapTrace
  io.brMissExec   := core.io.brMissExec
  io.brMissDecode := core.io.brMissDecode
  io.brDecodePc   := core.io.brDecodePc
  io.brDecodeKind := core.io.brDecodeKind
  io.icMiss       := core.io.icMiss
  io.fetched      := core.io.fetched
  io.dcMiss       := core.io.dcMiss
  io.brMissExecPc := core.io.brMissExecPc
  io.events       := VecInit(core.io.events.map(_.pad(4))).asUInt
  io.commitMisp   := core.io.commitMisp.asUInt
  io.cycleState   := core.io.cycleState.asUInt
  io.violationCount := core.io.violationCount
}
