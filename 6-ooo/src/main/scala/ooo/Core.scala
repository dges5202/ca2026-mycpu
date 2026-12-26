// SPDX-License-Identifier: MIT
package ooo

import chisel3._
import chisel3.util._
import ooo.commit.{RecoveryManager, Rob, RobComplete}
import ooo.common.{AgeTag, LutRam, LutRamWrite, MicroOp, ResetSweep, RasSnapshot, Redirect, UndoRecord}
import ooo.config.CoreConfig
import ooo.csr.{CsrFile, CsrOp, CoreEvents, CyclePartition, CycleState, Trap}
import ooo.exec.{DivUnit, IntAlu, IqWake, IssueQueue, MulUnit, PhysicalRegFile, PrfReadPort, ReplayQueue, StageHit, WakeLatency}
import ooo.frontend.{Frontend, ICache, IdealICache}
import ooo.mem.{CacheFlushManager, DCache, DevPort, IdealDMem, LoadResp, Lsq, LsqViolation, MainMemory, MemInit}

/** Per-commit architectural store side-effect (Lab TrapRetire.mem shape). */
class CommitMemTrace extends Bundle {
  val addr  = UInt(32.W)
  val write = Bool()
  val bytes = UInt(3.W)
  val data  = UInt(32.W)
}

/** Per-commit architectural trace for co-sim (PC, insn, rf write, store). */
class CommitTrace extends Bundle {
  val pc    = UInt(32.W)
  val inst  = UInt(32.W)
  val rd    = UInt(5.W)
  val rdVal = UInt(32.W)
  val mem   = Valid(new CommitMemTrace)
}

/** Trap / interrupt record (instruction does not retire). Separate from commit slots. */
class TrapTrace extends Bundle {
  val pc         = UInt(32.W)
  val inst       = UInt(32.W)
  val nextPc     = UInt(32.W)
  val cause      = UInt(32.W)
  val tval       = UInt(32.W)
  val interrupt  = Bool()
}

/** OoO core: M2 FE/BP/rename + M3 ROB/CSR/trap + IntALU/IQ/PRF/LSQ/Mul/Div + load replay
  * + memory ordering violation recovery with an RSD-style dependence predictor (M5).
  */
class Core(
    val conf: CoreConfig = CoreConfig.RsdMatched,
    val imemWords: Option[Seq[BigInt]] = None,
    val imemBase: Option[BigInt] = None,
    val dmemInit: Option[(BigInt, Seq[Int])] = None,
    val dmemReadLatency: Int = 0,
    /** (base, bytes): an empty main memory that the test bench fills through `io.memInit` (D-094); with
      * `idealCaches`, an empty instruction memory and data memory (D-095). */
    val memImage: Option[(BigInt, Int)] = None
) extends Module {
  implicit val c: CoreConfig = conf
  require(
    c.complexIssueWidth == 1 && c.loadIssueWidth == 1 && c.storeIssueWidth == 1,
    "Core has one complex, one load and one store lane (the same limits as RSD MicroArchConf.sv)"
  )
  private val nInt   = c.intIssueWidth
  private val nLanes = c.issueWidth
  private val CX     = c.complexLane
  private val LD     = c.loadLane
  private val ST     = c.storeLane

  val io = IO(new Bundle {
    val hartId         = Input(UInt(32.W))
    val active         = Input(Bool())
    /** The predictor tables are set after reset (one entry a cycle, as RSD while reset is held); fetch waits for it. */
    val ready          = Output(Bool())
    /** Writes one 64-bit entry of main memory, while the core is not active (with `memImage`, D-094). */
    val memInit        = Flipped(Valid(new MemInit))
    val redirect       = Input(new Redirect)
    val stall          = Input(Bool())
    val msip           = Input(Bool())
    val mtip           = Input(Bool())
    val meip           = Input(Bool())
    /** `mtime` of the CLINT, for the `time` CSRs. */
    val time           = Input(UInt(64.W))
    /** Instructions retired in this cycle (for SimCtrl's INSTRET). */
    val retireCount    = Output(UInt(3.W))
    val commitOk       = Output(Bool())
    val commitPc       = Output(Vec(c.commitWidth, Valid(UInt(32.W))))
    val commitTrace    = Output(Vec(c.commitWidth, Valid(new CommitTrace)))
    val trapTrace      = Output(Valid(new TrapTrace))
    /** UART, CLINT and SimCtrl (spec "Devices"); see [[DevPort]]. */
    val dev            = new DevPort
    val recoveryStart  = Input(Valid(new Bundle {
      val target       = UInt(32.W)
      val gh           = UInt(c.historyBits.W)
      val ras          = new RasSnapshot
      val youngerCount = UInt(c.robTagBits.W)
    }))
    val recoveryUndoIn = Input(Vec(c.renameWidth, new UndoRecord))
    val recoveryBusy   = Output(Bool())
    val lastPenalty    = Output(UInt(16.W))
    val penaltyValid   = Output(Bool())
    val trapValid      = Output(Bool())
    val mcycle         = Output(UInt(64.W))
    val minstret       = Output(UInt(64.W))
    val handlerPc      = Output(UInt(32.W))
    val irqValid       = Output(Bool())
    val replayCountLoadMiss = Output(UInt(32.W))
    val violationCount      = Output(UInt(32.W))
    /** Test visibility (M6 counters): a branch mispredict found at execute / a redirect found at decode, this cycle. */
    val brMissExec          = Output(Bool())
    val brMissDecode        = Output(Bool())
    val brDecodePc          = Output(UInt(32.W))
    val brDecodeKind        = Output(UInt(2.W))
    /** Test visibility: an I$ miss starts this cycle (never with `idealCaches`). */
    val icMiss              = Output(Bool())
    /** Test visibility: instructions that leave IF this cycle (`Frontend.io.fetched`). */
    val fetched             = Output(UInt(log2Ceil(conf.fetchWidth + 1).W))
    /** Test visibility: a load that missed the D$ gets an MSHR this cycle (RSD's `loadMiss`; never with `idealCaches`). */
    val dcMiss              = Output(Bool())
    /** For the cycle accounting: what holds in this cycle. */
    val cycleState          = Output(new CycleState)
    /** The events of this cycle, for the counters. */
    val events              = Output(CoreEvents.vector)
    /** Test visibility: this slot commits a branch or jump that execute had to correct. `brMissExec` counts the wrong path too. */
    val commitMisp          = Output(Vec(c.commitWidth, Bool()))
    /** Test visibility: the branch of `brMissExec`. */
    val brMissExecPc        = Output(UInt(32.W))
    /** Test visibility: a flush squashed a live uop in this stage (bits in `StageHit`). */
    val flushHit            = Output(UInt(StageHit.n.W))
    /** Test visibility: lanes that the issue queue issues on this cycle. */
    val issued              = Output(UInt(conf.issueWidth.W))
  })

  val frontend = Module(new Frontend)
  val recovery = Module(new RecoveryManager)
  val rob      = Module(new Rob)
  val csr      = Module(new CsrFile(conf.resetPc.toLong, conf.hpmCounters))
  val prf      = Module(new PhysicalRegFile(
    readPorts = 2 * nLanes + c.commitWidth, // 2 per lane, as RSD REG_READ_NUM; the rest for commitTrace
    writePorts = nInt + 3,                  // int lanes, load, mul, div
    bypass = false,
    wakePorts = nInt + 3                    // int lanes, load hit, mul, load response
  ))
  val iq       = Module(new IssueQueue(prf.readySetPorts + 1)) // + the load response of this cycle (D-156)
  val replayQ  = Module(new ReplayQueue(nLanes))
  val alus     = Seq.fill(nInt)(Module(new IntAlu))
  io.fetched := frontend.io.fetched
  private val icBusy = Wire(Bool())
  private val stMissStart = WireDefault(false.B)
  private val mshrsBusy   = WireDefault(false.B)
  /** Main memory with RSD's timing behind RSD's I$ and D$ (M5); otherwise the ideal ones (unit tests). */
  private val realMem = (imemWords.isDefined || memImage.isDefined) && !c.idealCaches
  val lsq      = Module(new Lsq(dcache = realMem))
  val mul      = Module(new MulUnit)
  val div      = Module(DivUnit())
  val dmem     = dmemInit match {
    case _ if memImage.isDefined && c.idealCaches =>
      Module(new IdealDMem(sizeBytes = memImage.get._2, baseAddr = memImage.get._1, readLatencyCycles = dmemReadLatency))
    case Some((base, bytes)) =>
      Module(new IdealDMem(sizeBytes = 8192, baseAddr = base, initBytes = bytes, readLatencyCycles = dmemReadLatency))
    case None =>
      Module(new IdealDMem(sizeBytes = 8192, baseAddr = conf.resetPc, readLatencyCycles = dmemReadLatency))
  }

  /** fence.i flushes both caches (RSD CacheFlushManager); with the ideal ones there is nothing to flush. */
  val flushMgr = Module(new CacheFlushManager)
  if (!realMem) {
    for (p <- Seq(flushMgr.io.ic, flushMgr.io.dc)) {
      p.reqAck   := true.B
      p.complete := true.B
    }
  }

  if (realMem) {
      // One memory for instructions and data: the program image, and `dmemInit` where the image has nothing.
      // At least 8 KiB (as IdealDMem). Fetch outside the image faults, as with IdealICache. With `memImage`: an
      // empty memory that the test bench fills (D-094); fetch outside it faults.
      val iBase  = memImage.map(_._1).getOrElse(imemBase.getOrElse(conf.resetPc))
      val iBytes = imemWords.getOrElse(Seq.empty).flatMap(w => (0 until 4).map(b => ((w >> (8 * b)) & 0xff).toInt))
      val (dBase, dBytes) = dmemInit.getOrElse((iBase, Seq.empty[Int]))
      val lo     = (iBase min dBase) & ~BigInt(7)
      val hi     = (iBase + iBytes.length) max (dBase + dBytes.length)
      val size   = 1 << log2Ceil(((hi - lo).toInt max 8192 max memImage.map(_._2).getOrElse(0)))
      val image  = (0 until (hi - lo).toInt).map { i =>
        val a = lo + i
        if (a >= iBase && a < iBase + iBytes.length) iBytes((a - iBase).toInt)
        else if (a >= dBase && a < dBase + dBytes.length) dBytes((a - dBase).toInt)
        else 0
      }
      val memory = Module(new MainMemory(size, lo, image))
      memory.io.init := io.memInit
      dmem.init.valid := false.B
      dmem.init.bits  := DontCare
      val iEnd   = if (memImage.isDefined) lo + size else iBase + iBytes.length
      val icache = Module(new ICache(memory.serialBits, a => a >= iBase.U && a < iEnd.U))
      io.icMiss := icache.io.missStart
      icBusy    := icache.io.missBusy
      val dcache = Module(new DCache(memory.serialBits, lsq.pa))
      frontend.io.imem <> icache.io.fetch
      // RSD MemoryAccessController: the I$ first, then the D$
      memory.io.req.valid := icache.io.mem.valid || dcache.io.mem.valid
      memory.io.req.bits  := Mux(icache.io.mem.valid, icache.io.mem.bits, dcache.io.mem.bits)
      icache.io.mem.ready := memory.io.req.ready
      dcache.io.mem.ready := memory.io.req.ready && !icache.io.mem.valid
      icache.io.memSerial    := memory.io.nextSerial
      icache.io.memResp      := memory.io.resp
      dcache.io.memSerial    := memory.io.nextSerial
      dcache.io.memWSerial   := memory.io.nextWriteSerial
      dcache.io.memResp      := memory.io.resp
      dcache.io.memWriteDone := memory.io.writeDone
      dcache.io.flushTag     := lsq.io.flushTag
      dcache.io.load  <> lsq.io.dcLoad
      io.dcMiss   := dcache.io.missStart
      stMissStart := dcache.io.storeMissStart
      mshrsBusy   := dcache.io.mshrsBusy
      dcache.io.store <> lsq.io.dcStore
      flushMgr.io.ic <> icache.io.flush
      flushMgr.io.dc <> dcache.io.flush
  } else {
    io.icMiss := false.B
    icBusy    := false.B
    io.dcMiss := false.B
    dmem.init.valid := io.memInit.valid && io.memInit.bits.dataSide
    dmem.init.bits  := io.memInit.bits
    (imemWords, memImage) match {
    case (_, Some((base, bytes))) =>
      val imem = Module(new IdealICache(Seq.empty, base, loadWords = bytes / 4))
      frontend.io.imem <> imem.io
      imem.init.valid := io.memInit.valid && !io.memInit.bits.dataSide
      imem.init.bits  := io.memInit.bits
    case (Some(words), None) =>
      val imem = Module(new IdealICache(words, imemBase.getOrElse(conf.resetPc)))
      frontend.io.imem <> imem.io
      imem.init.valid := false.B
      imem.init.bits  := DontCare
    case (None, None) =>
      frontend.io.imem.req.ready       := false.B
      frontend.io.imem.resp.valid      := false.B
      frontend.io.imem.resp.bits.data  := 0.U
      frontend.io.imem.resp.bits.fault := false.B
      frontend.io.imem.hit             := true.B
      frontend.io.imem.more.foreach(_ := false.B)
      frontend.io.imem.moreData.foreach(_ := 0.U)
      frontend.io.imem.resp.bits.serial := 0.U
      frontend.io.imem.moreSerial.foreach(_ := 0.U)
      frontend.io.imem.opts.flatten.foreach { o => o.valid := false.B; o.bits := 0.U }
    }
  }
  if (!realMem) Lsq.tieOffDCache(lsq)

  recovery.io.start  := io.recoveryStart
  recovery.io.undoIn := io.recoveryUndoIn

  // Mispredict being acted on this cycle: computed in EX, reported from WB, recovered in the cycle
  // after WB (RSD `IntegerRegisterWriteStage` -> `RecoveryManager` PHASE_RECOVER_0).
  val exMispValid  = RegInit(false.B)
  val exMispTag    = Reg(UInt(c.robTagBits.W))
  val exMispTarget = Reg(UInt(32.W))
  val exMispPc     = Reg(UInt(32.W)) // only for io.brMissExecPc
  val exMispGh     = Reg(UInt(c.historyBits.W))

  // Back-end stages of every issue lane (int, complex, load, store): SC (select) -> IS -> RR -> EX, then
  // int WB; mem MT, MA, WB; complex EX2, EX3, WB (D-016, RSD *BackEnd).
  val isV          = RegInit(VecInit(Seq.fill(nLanes)(false.B)))
  val isFromReplay = RegInit(VecInit(Seq.fill(nLanes)(false.B)))
  val isReplayU    = Reg(Vec(nLanes, new MicroOp))
  val isTag        = Reg(Vec(nLanes, UInt(c.robTagBits.W)))
  val isDivCx      = RegInit(false.B)
  val rrV  = RegInit(VecInit(Seq.fill(nLanes)(false.B)))
  val rrU  = Reg(Vec(nLanes, new MicroOp))
  val exV  = RegInit(VecInit(Seq.fill(nLanes)(false.B)))
  val exU  = Reg(Vec(nLanes, new MicroOp))
  val exA  = Reg(Vec(nLanes, UInt(32.W)))
  val exB  = Reg(Vec(nLanes, UInt(32.W)))
  val exOk = Reg(Vec(nLanes, Bool())) // both operands hold real data; otherwise the uop is replayed
  val exOk1, exOk2 = Reg(Vec(nLanes, Bool())) // each operand, for the replay causes

  val flushValid  = Wire(Bool())
  val flushTag    = Wire(UInt(c.robTagBits.W))
  val takeExcTrap = Wire(Bool())
  val takeIrq     = Wire(Bool())
  val takeTrap    = takeExcTrap || takeIrq
  val takeRefetch = Wire(Bool()) // device load at the ROB head, to fetch again serialized (D-092)
  val mretRedir   = Wire(Bool())
  val mretTarget  = Wire(UInt(32.W))

  // Squash test for a uop in a pipeline stage: strictly younger than this cycle's flush point.
  def killed(tag: UInt): Bool = flushValid && AgeTag.isOlder(flushTag, tag, c.robTagBits)

  // Ordering violation (D-015): found in MT, carried through MA and WB, acted on in the cycle after WB
  // (RSD reports it from MemoryRegisterWriteStage and recovers in the next cycle) by re-fetching
  // from the violating load. An older mispredict / trap / mret in that cycle wins (it kills the load).
  // The flush of the cycle it was found in is checked in MA, against that flush kept in registers (D-123: the
  // violation search was on the slowest path, before this check).
  val violMtFlV = RegNext(flushValid, false.B)
  val violMtFl  = RegNext(flushTag)
  // violLate (D-150): the LSQ splits the oldest-load tree across MA and WB, so `violation` and `violationInfo` arrive
  // together in WB; the flush of MT cleared `lq.valid` in MA, `violMtFl` holds the flush of MA, and `killed` checks WB.
  val (violReg, violInfo) = if (c.violLate) {
    val wb = WireInit(lsq.io.violation.bits)
    wb.pc     := lsq.io.violationInfo.pc
    wb.ghSnap := lsq.io.violationInfo.ghSnap
    val wbV = lsq.io.violation.valid && !(violMtFlV && AgeTag.isOlder(violMtFl, wb.robTag, c.robTagBits))
    (RegNext(wbV && !killed(wb.robTag), false.B), RegNext(wb))
  } else {
    val violMaV0  = RegNext(lsq.io.violation.valid, false.B)
    val violMa    = RegNext(lsq.io.violation.bits)
    val violMaV   = violMaV0 && !(violMtFlV && AgeTag.isOlder(violMtFl, violMa.robTag, c.robTagBits))
    val violWbV0  = RegNext(violMaV && !killed(violMa.robTag), false.B)
    val violWb    = RegNext({ val v = WireInit(violMa); v.pc := lsq.io.violationInfo.pc; v.ghSnap := lsq.io.violationInfo.ghSnap; v })
    (RegNext(violWbV0 && !killed(violWb.robTag), false.B), RegNext(violWb))
  }
  val violValid =
    violReg && !io.redirect.valid && !recovery.io.redirect.valid && !takeTrap && !takeRefetch && !mretRedir &&
      !(exMispValid && AgeTag.isOlder(exMispTag, violInfo.robTag, c.robTagBits))
  val violFlushTag = violInfo.robTag - 1.U // squash the load itself and everything younger

  // fence.i (RSD EXEC_STATE_REFETCH_NEXT): once the caches are flushed it goes on to MT, where it is marked,
  // and like an ordering violation it is acted on in the cycle after WB: everything younger is flushed
  // and fetch starts again at pc + 4, with the fence.i's history and RAS.
  val fiReg   = RegInit(false.B)
  val fiInfo  = Reg(new MicroOp)
  val fiValid = fiReg && !io.redirect.valid && !recovery.io.redirect.valid && !takeTrap && !takeRefetch && !mretRedir

  val feRedirect = Wire(new Redirect)
  feRedirect.valid :=
    io.redirect.valid || recovery.io.redirect.valid || exMispValid || violValid || takeTrap || takeRefetch ||
      mretRedir || fiValid
  feRedirect.target := MuxCase(
    exMispTarget,
    Seq(
      takeTrap                   -> csr.io.trap.handler_pc,
      takeRefetch                -> rob.io.trapPc,
      mretRedir                  -> mretTarget,
      io.redirect.valid          -> io.redirect.target,
      recovery.io.redirect.valid -> recovery.io.redirect.target,
      fiValid                    -> (fiInfo.pc + 4.U),
      violValid                  -> violInfo.pc
    )
  )

  // RN allocates ROB, LQ, SQ and physical registers; DS writes the IQ one cycle later and never stalls
  // (RSD RenameStage / DispatchStage). RN therefore counts the group in DS as already in the IQ.
  val dsV    = RegInit(VecInit(Seq.fill(c.renameWidth)(false.B)))
  val dsU    = Reg(Vec(c.renameWidth, new MicroOp))
  val iqRoom = iq.io.count +& PopCount(dsV) <= (c.iqEntries - c.renameWidth).U

  // Serialized ops (D-090, RSD `RenameStageSerializer`): one waits in RN until the ROB is empty (a fence also
  // until the SQ is empty); once it is renamed, RN waits until it has retired and the SQ is empty, so no
  // younger instruction executes before it. Unlike RSD, a serialized op that comes just as that wait ends
  // starts a wait of its own.
  val robEmpty = rob.io.empty
  val serWait  = RegInit(false.B)
  val serStall = Mux(
    serWait,
    !(robEmpty && lsq.io.sqEmpty),
    frontend.io.rnSerial && (!robEmpty || (frontend.io.rnFence && !lsq.io.sqEmpty))
  )

  val backStall =
    serStall || !rob.io.enqReady || !iqRoom || iq.io.renameHold || !lsq.io.sqReady || !lsq.io.lqReady ||
      exMispValid || violValid || takeTrap || takeRefetch || mretRedir || fiValid
  // A pending interrupt stops fetch, so that the pipeline gets empty (RSD `InterruptController`).
  frontend.io.active   := io.active && !recovery.io.busy && !csr.io.irq.valid
  frontend.io.redirect := feRedirect
  frontend.io.serialNext := takeRefetch
  frontend.io.stall    := io.stall || recovery.io.busy || backStall
  frontend.io.undo     := Mux(rob.io.walkBusy || rob.io.trapDrop, rob.io.undoOut, recovery.io.undoOut)
  frontend.io.commit   := rob.io.commit
  // Training deferred (D-073 / D-075).
  // frontend.io.bpUpd: driven from the int lanes' WB below
  frontend.io.ghRestore.valid := recovery.io.ghRestore.valid || exMispValid || violValid || takeRefetch || fiValid
  frontend.io.ghRestoreShift  := !recovery.io.ghRestore.valid && !fiValid && !violValid && !takeRefetch && exMispValid
  frontend.io.ghRestore.bits := Mux(
    recovery.io.ghRestore.valid,
    recovery.io.ghRestore.bits,
    Mux(fiValid, fiInfo.ghSnap, Mux(violValid, violInfo.ghSnap, Mux(takeRefetch, lsq.io.headGh, exMispGh)))
  )
  frontend.io.rasRestore.valid := recovery.io.rasRestore.valid || exMispValid || violValid || takeRefetch || fiValid
  frontend.io.rasRestore.bits := Mux(
    recovery.io.rasRestore.valid,
    recovery.io.rasRestore.bits,
    rob.io.ras
  )
  // The instruction to recover at has just completed, or is the ROB head, so its ROB entry is still its own.
  rob.io.rasIdx := AgeTag.index(
    Mux(fiValid, fiInfo.robTag, Mux(violValid, violInfo.robTag, Mux(takeRefetch, rob.io.headTag, exMispTag))), c.robTagBits)

  val dispReady =
    !serStall && !recovery.io.busy && !recovery.io.redirect.valid && !exMispValid && !violValid && !takeTrap &&
      !takeRefetch && !mretRedir && !fiValid &&
      rob.io.enqReady && iqRoom && !iq.io.renameHold && lsq.io.sqReady && lsq.io.lqReady

  // Memory dependence predictor (RSD MemoryDependencyPredictor): one sticky bit per PC[11:2],
  // set on a violation, cleared only by reset. A predicted load waits for all older store addresses.
  val mdpIdxBits = log2Ceil(c.mdpEntries)
  def mdpIdx(pc: UInt): UInt = pc(mdpIdxBits + 1, 2)
  // In LUT RAM, cleared one entry a cycle after reset (as the branch predictor's tables, which take as long or longer:
  // fetch waits for those).
  require(c.mdpEntries <= c.btbEntries)
  private val (mdpSwp, mdpSwpIdx) = ResetSweep(c.mdpEntries)
  private val mdpWr = Wire(Valid(new LutRamWrite(c.mdpEntries, 1)))
  mdpWr.valid     := violReg
  mdpWr.bits.addr := mdpIdx(violInfo.pc)
  mdpWr.bits.data := 1.U
  io.ready := frontend.io.bpReady && !mdpSwp
  private val mdpRd = LutRam(c.mdpEntries, 1, frontend.io.out.map(u => mdpIdx(u.pc)), ResetSweep.write(mdpWr, mdpSwp, mdpSwpIdx), clock)
  val violCount = RegInit(0.U(32.W))
  when(violValid) {
    violCount := violCount + 1.U
  }
  io.violationCount := violCount
  io.brMissExec     := exMispValid
  io.brMissExecPc   := exMispPc
  io.brMissDecode   := frontend.io.decodeRedirect.valid
  io.brDecodePc     := frontend.io.decodeInfoPc
  io.brDecodeKind   := frontend.io.decodeInfoKind

  // the group leaves RN (`frontend.io.out` valid) exactly when this holds as well as `dispReady`
  lsq.io.enqGo := dispReady && frontend.io.rnReady && !io.stall && !io.redirect.valid
  for (i <- 0 until c.renameWidth) {
    val u = frontend.io.out(i)
    val isTrapUop = u.exception // ecall/ebreak / fetch fault
    val v = u.valid && dispReady
    rob.io.enq(i).valid          := v
    rob.io.enqRas(i)             := frontend.io.outRas(i)
    rob.io.enq(i).bits.pc        := u.pc
    rob.io.enq(i).bits.inst      := u.inst
    rob.io.enq(i).bits.lrd       := u.lrd
    rob.io.enq(i).bits.prd       := u.prd
    rob.io.enq(i).bits.stalePrd  := u.stalePrd
    rob.io.enq(i).bits.hasRd     := u.hasRd
    rob.io.enq(i).bits.serialize := u.serialize
    rob.io.enq(i).bits.exception := u.exception
    rob.io.enq(i).bits.cause     := u.cause
    rob.io.enq(i).bits.btbMisp   := u.btbMisp
    rob.io.enq(i).bits.lsqIdx    := Mux(u.isStore, lsq.io.storeEnqIdx(i), lsq.io.loadEnqIdx(i))

    val iqOp = Wire(new MicroOp)
    iqOp := u
    iqOp.robTag := rob.io.enqTags(i)
    iqOp.mdpWait := mdpRd(i).asBool // read in RN, used in DS, as RSD
    iqOp.lsqIdx  := Mux(u.isStore, lsq.io.storeEnqIdx(i), lsq.io.loadEnqIdx(i)) // D-135
    dsV(i) := v && !isTrapUop
    dsU(i) := iqOp
    iq.io.enq(i).valid := dsV(i) // a flush kills the whole group; the IQ drops it (D-148)
    iq.io.enq(i).bits  := dsU(i)

    lsq.io.storeEnq(i).valid := frontend.io.rnValid(i) && u.isStore && !isTrapUop // dispatched with `enqGo`
    lsq.io.storeEnq(i).bits  := rob.io.enqTags(i)
    lsq.io.loadEnq(i).valid  := frontend.io.rnValid(i) && u.isLoad && !isTrapUop
    lsq.io.loadEnq(i).bits   := rob.io.enqTags(i)

    prf.io.allocClear(i).valid := v && u.hasRd
    prf.io.allocClear(i).bits  := u.prd
  }
  assert(!iq.io.enq.map(_.valid).reduce(_ || _) || iq.io.enqReady, "DS found the IQ full")
  when(feRedirect.valid) {
    serWait := false.B
  }.elsewhen(rob.io.enq(0).valid && frontend.io.rnSerial) {
    serWait := true.B
  }.elsewhen(serWait && robEmpty && lsq.io.sqEmpty) {
    serWait := false.B
  }
  iq.io.readyMask  := prf.io.readyMask
  iq.io.allocClear := prf.io.allocClear
  iq.io.robHeadTag := rob.io.headTag

  // Exception trap at ROB head (D-075)
  takeExcTrap := rob.io.trapValid
  // Interrupt: when no instruction is left from IF to the ROB (RSD `wholePipelineEmpty`). Every redirect
  // has then reached fetch, so its PC is the next instruction in program order, whatever retired last.
  // (the front end's occupancy from registers: D-120, the I$ hit of the line buffer was on the slowest path)
  // Taken a cycle after the pipeline is seen empty (D-136: the ROB's count, a subtraction of its pointers, was before the
  // flush and the dispatch decision on a slowest path). Nothing can enter the ROB in between: rename was empty too.
  // Fetch is stopped while the interrupt is pending, and bit 0 of `occupiedR` includes in-flight I$ requests (D-150),
  // so seen with `occupiedR === 0` the pipeline is still empty when the interrupt is taken (D-148, an assert below).
  val irqSeen = RegNext(csr.io.irq.valid && frontend.io.occupiedR === 0.U && robEmpty &&
    !rob.io.walkBusy && !recovery.io.busy && !takeIrq, false.B)
  // The interrupt seen then is the one taken, in mcause, the vector and the trace alike (D-144): a device line
  // may still change in between (a software interrupt set by a store that has just retired).
  val irqCause  = RegNext(csr.io.irq.cause)
  val irqMcause = RegNext(csr.io.irq.mcause)
  takeIrq := irqSeen
  assert(!irqSeen || frontend.io.occupiedR === 0.U, "an interrupt taken with an instruction in IF to RN")

  // A device load that was not serialized, at the ROB head: flushed like a trap, without the trap (D-092).
  takeRefetch := rob.io.refetchValid && !recovery.io.redirect.valid
  rob.io.trapDrop := takeExcTrap || takeRefetch

  flushValid :=
    recovery.io.redirect.valid || exMispValid || violValid || takeExcTrap || takeRefetch || mretRedir || fiValid
  flushTag := MuxCase(
    0.U,
    Seq(
      recovery.io.redirect.valid -> 0.U,
      takeExcTrap                -> rob.io.trapTag,
      takeRefetch                -> rob.io.trapTag,
      mretRedir                  -> exU(LD).robTag,
      fiValid                    -> fiInfo.robTag,
      violValid                  -> violFlushTag,
      exMispValid                -> exMispTag
    )
  )
  iq.io.flushTag.valid  := flushValid
  iq.io.flushTag.bits   := flushTag
  rob.io.flushTag.valid := flushValid
  rob.io.flushTag.bits  := flushTag
  rob.io.mispTag.valid  := exMispValid
  rob.io.mispTag.bits   := exMispTag
  io.commitMisp         := rob.io.commitMisp

  lsq.io.commit         := rob.io.commit
  lsq.io.flushTag.valid := flushValid
  // An exception flush also removes the trapping load or store itself from the LSQ.
  lsq.io.flushTag.bits  :=
    Mux((takeExcTrap || takeRefetch) && !recovery.io.redirect.valid, rob.io.trapTag - 1.U, flushTag)
  dmem.io.read       <> lsq.io.dmemRead
  dmem.io.write      <> lsq.io.dmemWrite
  io.dev             <> lsq.io.dev
  lsq.io.robHeadTag  := rob.io.headTag
  lsq.io.robHeadIdx  := rob.io.headLsqIdx

  for (i <- 0 until rob.io.complete.length) {
    rob.io.complete(i).valid := false.B
    rob.io.complete(i).bits  := 0.U.asTypeOf(new RobComplete)
  }

  // Default CSR / mret idle; overridden when a serialize op issues.
  csr.io.csr.cmd.valid         := false.B
  csr.io.csr.cmd.bits.op       := CsrOp.Rw
  csr.io.csr.cmd.bits.imm      := false.B
  csr.io.csr.cmd.bits.addr     := 0.U
  csr.io.csr.cmd.bits.rs1      := 0.U
  csr.io.csr.cmd.bits.rs1_data := 0.U
  csr.io.mret.valid            := false.B
  mretRedir                    := false.B
  mretTarget                   := csr.io.mret.pc

  def anyLane(f: Int => Bool): Bool = (0 until nLanes).map(f).reduce(_ || _)

  // ==== SC: select. The replay queue has priority over the IQ (RSD `replay` overrides IS). ====
  iq.io.issueBlock := replayQ.io.popFire || replayQ.io.almostFull
  io.issued        := VecInit(iq.io.issue.map(_.valid)).asUInt
  for (p <- 0 until nLanes) {
    val scV = Mux(replayQ.io.popFire, replayQ.io.pop(p).valid, iq.io.issue(p).valid)
    // ==== IS, RR ====
    // The tag of what the IQ issues comes from its entries (D-143), and the uop RAM is read in IS from the registered
    // index while the replay uop is latched straight from `headUops`, off `popFire` (D-151).
    val scTag = Mux(replayQ.io.popFire, replayQ.io.pop(p).bits.robTag, iq.io.wake(p).robTag)
    isV(p)          := scV && !killed(scTag)
    isTag(p)        := scTag
    isFromReplay(p) := replayQ.io.popFire
    isReplayU(p)    := replayQ.io.pop(p).bits
    val isUop = Mux(isFromReplay(p), isReplayU(p), iq.io.issue(p).bits)
    assert(!isV(p) || isUop.robTag === isTag(p), "IS uop disagrees with IS tag")
    rrV(p) := isV(p) && !killed(isTag(p))
    when(isV(p)) {
      rrU(p) := isUop
    }
  }
  isDivCx := Mux(replayQ.io.popFire, replayQ.io.pop(CX).bits.isDivOp, iq.io.wake(CX).isDivOp)

  // ---- Wakeup by known latency, from the IQ select (replayed uops woke their dependents before) ----
  // Delay a wakeup so that a dependent can be selected `latency` cycles after its producer.
  def wakeAfter(latency: Int, valid: Bool, u: IqWake): Valid[UInt] = {
    var v   = valid && u.hasRd
    var prd = u.prd
    var tag = u.robTag
    for (_ <- 1 until latency) {
      v = RegNext(v && !killed(tag), false.B)
      prd = RegNext(prd)
      tag = RegNext(tag)
    }
    val w = Wire(Valid(UInt(c.prfIdxBits.W)))
    w.valid := v
    w.bits  := prd
    w
  }
  for (p <- 0 until nInt) {
    prf.io.wake(p) := wakeAfter(WakeLatency.Alu, iq.io.issue(p).valid, iq.io.wake(p))
  }
  // Loads wake their dependents as if they hit; a CSR op has the same latency. A load that the
  // dependence predictor holds, or that returns late, wakes them when the data returns.
  val issLd = iq.io.issue(LD)
  val wkLd  = iq.io.wake(LD)
  prf.io.wake(nInt) := wakeAfter(
    WakeLatency.Mem + (if (c.deepLoad) 1 else 0),
    issLd.valid && (wkLd.serialize || !wkLd.mdpWait),
    wkLd
  )
  val issCx = iq.io.issue(CX)
  val wkCx  = iq.io.wake(CX)
  prf.io.wake(nInt + 1) := wakeAfter(WakeLatency.Complex, issCx.valid && !wkCx.isDivOp, wkCx)
  val ldResp = lsq.io.loadResp
  // A load that returns late wakes the IQ's entries in the cycle it returns, and sets `prf.ready` a cycle later, so
  // the LSQ's response does not reach the PRF's ready bits (D-156). In that next cycle the PRF's `readySet` still
  // carries it, for the entries that `enq` writes before `ready` has it.
  val ldWakeNow = Wire(Valid(UInt(c.prfIdxBits.W)))
  ldWakeNow.valid := ldResp.valid && ldResp.bits.hasRd && ldResp.bits.prd =/= 0.U
  ldWakeNow.bits  := ldResp.bits.prd
  prf.io.wake(nInt + 2).valid := RegNext(ldWakeNow.valid && !killed(ldResp.bits.robTag), false.B)
  prf.io.wake(nInt + 2).bits  := RegNext(ldResp.bits.prd)
  iq.io.readySet := VecInit(prf.io.readySet ++ Seq(ldWakeNow))

  // ==== EX, int lanes: ALU and branches; then WB ====
  val wbV      = RegInit(VecInit(Seq.fill(nInt)(false.B)))
  val wbU      = Reg(Vec(nInt, new MicroOp))
  val wbData   = Reg(Vec(nInt, UInt(32.W)))
  val wbMisp   = Reg(Vec(nInt, Bool()))
  val wbTarget = Reg(Vec(nInt, UInt(32.W)))
  val wbTaken  = Reg(Vec(nInt, Bool()))
  val wbFault  = Reg(Vec(nInt, Bool())) // taken jump or branch to a target that is not word-aligned
  val exWen    = Wire(Vec(nInt, Bool()))
  val exData   = Wire(Vec(nInt, UInt(32.W)))
  for (p <- 0 until nInt) {
    val u  = exU(p)
    val go = exV(p) && exOk(p)
    alus(p).io.pc         := u.pc
    alus(p).io.inst       := u.inst
    alus(p).io.rs1Val     := exA(p)
    alus(p).io.rs2Val     := exB(p)
    alus(p).io.predTaken  := u.predTaken
    alus(p).io.predTarget := u.predTarget
    exWen(p)  := go && u.hasRd
    exData(p) := alus(p).io.out.rdVal

    wbV(p)      := go && !killed(u.robTag)
    wbU(p)      := u
    wbData(p)   := exData(p)
    val misaligned = alus(p).io.out.taken && alus(p).io.out.target(1)
    wbFault(p)  := misaligned
    wbMisp(p)   := alus(p).io.out.mispredict && !misaligned // it traps at the ROB head instead
    wbTarget(p) := alus(p).io.out.target
    wbTaken(p)  := alus(p).io.out.taken

    // Predictor training at WB, wrong path included (RSD IntegerRegisterWriteStage `brResult`)
    val upd = frontend.io.bpUpd(p)
    upd.valid        := wbV(p) && !killed(wbU(p).robTag) && (wbU(p).isBranch || wbU(p).isJal || wbU(p).isJalr)
    upd.bits.pc      := wbU(p).pc
    upd.bits.target  := wbTarget(p)
    upd.bits.taken   := wbTaken(p)
    upd.bits.isCond  := wbU(p).isBranch
    upd.bits.gh      := wbU(p).ghSnap
    upd.bits.phtPrev := wbU(p).phtPrev
    upd.bits.misp    := wbMisp(p)

    prf.io.write(p).en   := wbV(p) && wbU(p).hasRd // a misaligned jump writes its link too: see `mtR.hasRd`
    prf.io.write(p).addr := wbU(p).prd
    prf.io.write(p).data := wbData(p)

    rob.io.complete(p).valid          := wbV(p)
    rob.io.complete(p).bits.robTag    := wbU(p).robTag
    rob.io.complete(p).bits.exception := wbFault(p)
    rob.io.complete(p).bits.cause     := Trap.InstMisaligned.U
    rob.io.complete(p).bits.tval      := wbTarget(p)
  }

  // ==== EX, load lane: address, or CSR / mret / wfi / fence at the ROB head (RSD MemoryExecutionStage) ====
  /** The access of `size` (inst bits 13:12) at `addr` is not naturally aligned (T3-02). */
  def misaligned(addr: UInt, size: UInt): Bool = (size === 1.U && addr(0)) || (size === 2.U && addr(1, 0) =/= 0.U)

  val ldU    = exU(LD)
  val ldGo   = exV(LD) && exOk(LD)
  val ldAddr = exA(LD) + Cat(Fill(20, ldU.inst(31)), ldU.inst(31, 20))
  /** Nothing is at `addr`: an access fault (T3-02), which a misaligned access outranks. With a test's own image
    * instead of `memImage`, data is anywhere. */
  def noMemory(addr: UInt): Bool = memImage match {
    case Some((base, bytes)) => !(addr >= base.U && addr < (base + bytes).U || DevPort.isDevice(addr))
    case None                => false.B
  }
  def accessFault(addr: UInt, size: UInt): Bool = misaligned(addr, size) || noMemory(addr)

  val ldFlt  = ldGo && ldU.isLoad && accessFault(ldAddr, ldU.inst(13, 12)) // goes on as a fault, without the LSQ
  lsq.io.loadExec(0).valid         := ldGo && ldU.isLoad && !ldFlt
  lsq.io.loadExec(0).bits.robTag   := ldU.robTag
  lsq.io.loadExec(0).bits.idx      := ldU.lsqIdx
  lsq.io.loadExec(0).bits.prd      := ldU.prd
  lsq.io.loadExec(0).bits.hasRd    := ldU.hasRd
  lsq.io.loadExec(0).bits.addr     := ldAddr
  lsq.io.loadExec(0).bits.size     := ldU.inst(13, 12)
  lsq.io.loadExec(0).bits.unsigned := ldU.inst(14)
  lsq.io.loadExec(0).bits.mdpWait  := ldU.mdpWait
  lsq.io.loadExec(0).bits.pc       := ldU.pc
  lsq.io.loadExec(0).bits.ghSnap   := ldU.ghSnap
  lsq.io.loadExec(0).bits.serial   := ldU.devSerial
  // RSD `MemoryTagAccessStage`: a device load that was not renamed serialized does not access the device;
  // it completes marked for refetch, and is fetched again from the ROB head (D-092).
  val ldDevRef = ldGo && ldU.isLoad && !ldFlt && DevPort.isDevice(ldAddr) && !ldU.devSerial

  // Serialize ops were selected at the ROB head, so nothing older can flush or poison them.
  val ser   = exV(LD) && ldU.serialize
  val doCsr = ser && ldU.isCsr
  assert(!(ser && !exOk(LD)), "a serialize op read an invalid operand")
  when(doCsr) {
    csr.io.csr.cmd.valid := true.B
    csr.io.csr.cmd.bits.op := MuxLookup(ldU.inst(13, 12), CsrOp.Rw)(
      Seq(1.U -> CsrOp.Rw, 2.U -> CsrOp.Rs, 3.U -> CsrOp.Rc)
    )
    csr.io.csr.cmd.bits.imm      := ldU.inst(14)
    csr.io.csr.cmd.bits.addr     := ldU.inst(31, 20)
    csr.io.csr.cmd.bits.rs1      := ldU.inst(19, 15)
    csr.io.csr.cmd.bits.rs1_data := exA(LD)
  }
  when(ser && ldU.isMret) {
    csr.io.mret.valid := true.B
    mretRedir         := true.B
    mretTarget        := csr.io.mret.pc
  }
  // wfi without IRQ and fence retire as nops (D-075).
  // fence.i asks for the cache flush in EX; until it is done, it goes to the replay queue, which issues it
  // again then (RSD MemoryExecutionStage, ReplayQueue).
  val isFenceI = ser && ldU.isFence && ldU.inst(12)
  val fiHold   = isFenceI && !flushMgr.io.complete
  flushMgr.io.req := isFenceI

  // ==== EX, store lane: address and data ====
  val stU = exU(ST)
  val stAddr = exA(ST) + Cat(Fill(20, stU.inst(31)), stU.inst(31, 25), stU.inst(11, 7))
  val stFlt  = exV(ST) && exOk(ST) && accessFault(stAddr, stU.inst(13, 12)) // not written to the SQ
  lsq.io.storeExec(0).valid       := exV(ST) && exOk(ST) && !stFlt
  lsq.io.storeExec(0).bits.robTag := stU.robTag
  lsq.io.storeExec(0).bits.idx    := stU.lsqIdx
  lsq.io.storeExec(0).bits.addr   := stAddr
  lsq.io.storeExec(0).bits.data   := exB(ST)
  lsq.io.storeExec(0).bits.size   := stU.inst(13, 12)

  // ==== Record for replay: same cycle for every lane, so groups stay in issue order ====
  val recV = RegInit(VecInit(Seq.fill(nLanes)(false.B))) // uops with an invalid operand, after EX
  val recU = Reg(Vec(nLanes, new MicroOp))
  val recBad1, recBad2 = Reg(Vec(nLanes, Bool())) // which operand was invalid
  for (p <- 0 until nLanes) {
    recV(p) := exV(p) && (!exOk(p) || (if (p == LD) fiHold else false.B)) && !killed(exU(p).robTag)
    when(exV(p)) {
      recU(p)    := exU(p)
      recBad1(p) := exU(p).hasRs1 && !exOk1(p)
      recBad2(p) := exU(p).hasRs2 && !exOk2(p)
    }
    replayQ.io.push(p).valid := recV(p) && !killed(recU(p).robTag)
    replayQ.io.push(p).bits  := recU(p)
  }
  replayQ.io.flush.valid := flushValid
  replayQ.io.flush.bits  := flushTag

  // ---- Mispredict: the oldest one in WB, acted on in the next cycle ----
  val (mispAny, mispSel) = (0 until nInt)
    .map(p => (wbV(p) && wbMisp(p), p.U(log2Ceil(nInt).max(1).W)))
    .reduce { (a, b) =>
      val takeB = b._1 && (!a._1 || AgeTag.isOlder(wbU(b._2).robTag, wbU(a._2).robTag, c.robTagBits))
      (a._1 || b._1, Mux(takeB, b._2, a._2))
    }
  val mispU = wbU(mispSel)
  exMispValid  := mispAny && !killed(mispU.robTag)
  exMispPc     := mispU.pc
  exMispTag    := mispU.robTag
  exMispTarget := wbTarget(mispSel)
  // RSD `Gshare`: a mispredicted conditional branch restores its history with its real direction shifted in
  exMispGh := Mux(mispU.isBranch, Cat(mispU.ghSnap(c.historyBits - 2, 0), wbTaken(mispSel).asUInt), mispU.ghSnap)

  // ==== Load lane after EX: MT (LSQ read), MA, WB ====
  // A serialize op takes the same stages, so the LSQ returns no load in the cycle it is in MT. Younger
  // loads may be running then: only the serialize op itself waits for the ROB head.
  // With deepLoad the load answers a cycle later (D-124): everything of the lane goes through one more stage (XT) first.
  def xt[T <: Data](x: T): T = if (c.deepLoad) RegNext(x) else x
  def xtV(v: Bool, kill: Boolean): Bool =
    if (c.deepLoad) RegNext(if (kill) v && !killed(ldU.robTag) else v, false.B) else v
  val xtU      = xt(ldU)
  val mtLdV    = RegNext(xtV(ldGo && ldU.isLoad && !ldFlt && !ldDevRef, true) && !killed(xtU.robTag), false.B) // to detect a miss
  val mtLdU    = RegNext(xtU)
  val mtSerV   = RegNext(xtV(ser && !fiHold, false), false.B)
  // fence.i to fetch again from pc + 4 (above): MT, MA, WB, then the cycle after
  val mtFiV = RegNext(xtV(isFenceI && !fiHold, false), false.B)
  val maFiV = RegNext(mtFiV && !killed(mtLdU.robTag), false.B)
  val maFiU = RegNext(mtLdU)
  val wbFiV = RegNext(maFiV && !killed(maFiU.robTag), false.B)
  val wbFiU = RegNext(maFiU)
  fiReg  := wbFiV && !killed(wbFiU.robTag)
  fiInfo := wbFiU
  val mtSerBad = RegNext(xt(doCsr && csr.io.csr.illegal))
  val mtSerVal = RegNext(xt(csr.io.csr.rdata))
  val mtFltV   = RegNext(xtV(ldFlt, true) && !killed(xtU.robTag), false.B) // faulting load: takes the slot like a CSR op
  val mtFltAdr = RegNext(xt(ldAddr))
  val mtFltMis = RegNext(xt(misaligned(ldAddr, ldU.inst(13, 12))))
  val mtRefV   = RegNext(xtV(ldDevRef, true) && !killed(xtU.robTag), false.B) // takes the slot like a CSR op, no data
  lsq.io.respHold := mtSerV || mtFltV || mtRefV
  lsq.io.respHoldNext := (if (c.deepLoad) xtV(ser && !fiHold, false) || xtV(ldFlt, true) || xtV(ldDevRef, true) else false.B)

  val mtR = Wire(new LoadResp)
  mtR := ldResp.bits
  when(mtSerV || mtFltV || mtRefV) {
    mtR.robTag := mtLdU.robTag
    mtR.prd    := mtLdU.prd
    // A load that faults or is fetched again writes its register too, with any value: the instructions that read it are
    // flushed with it. Without a value they went around in the replay queue, where they could keep an older one from issuing.
    mtR.hasRd  := mtLdU.hasRd && !mtSerBad
  }
  val maV   = RegNext((ldResp.valid || mtSerV || mtFltV || mtRefV) && !killed(mtR.robTag), false.B)
  val maRef = RegNext(mtRefV)
  val maR   = RegNext(mtR)
  // A load's data comes in MA (the D$'s lines are in block RAM).
  val maData = Mux(RegNext(mtSerV || mtFltV || mtRefV), RegNext(mtSerVal), lsq.io.loadData)
  val maBad = RegNext(mtSerV && mtSerBad || mtFltV)
  val maMis = RegNext(mtFltV && mtFltMis)
  val maNoM = RegNext(mtFltV && !mtFltMis)
  val maAdr = RegNext(mtFltAdr)
  val mwV   = RegNext(maV && !killed(maR.robTag), false.B)
  val mwR   = RegNext(maR)
  val mwData = RegNext(maData)
  val mwBad = RegNext(maBad)
  val mwMis = RegNext(maMis)
  val mwNoM = RegNext(maNoM)
  val mwAdr = RegNext(maAdr)
  val mwRef = RegNext(maRef)
  prf.io.write(nInt).en                := mwV && mwR.hasRd
  prf.io.write(nInt).addr              := mwR.prd
  prf.io.write(nInt).data              := mwData
  rob.io.complete(nInt).valid          := mwV
  rob.io.complete(nInt).bits.robTag    := mwR.robTag
  rob.io.complete(nInt).bits.exception := mwBad
  rob.io.complete(nInt).bits.cause     :=
    Mux(mwMis, Trap.LoadMisaligned.U(5.W), Mux(mwNoM, Trap.LoadAccessFault.U(5.W), Trap.Illegal.U(5.W)))
  rob.io.complete(nInt).bits.tval      := mwAdr
  rob.io.complete(nInt).bits.refetch   := mwRef

  // ==== Store lane after EX: MT (SQ write, order check), MA, WB ====
  // A faulting store skips the SQ and joins in MT; one store leaves EX per cycle, so never with stDone.
  val stDone = lsq.io.storeDone(0) // already gated by this cycle's flush
  val mtSFV  = RegNext(stFlt && !killed(stU.robTag), false.B)
  val mtSFT  = RegNext(stU.robTag)
  val mtSFA  = RegNext(stAddr)
  val mtSFM  = RegNext(misaligned(stAddr, stU.inst(13, 12)))
  val mtSF   = mtSFV && !killed(mtSFT)
  val maSV   = RegNext(stDone.valid || mtSF, false.B)
  val maST   = RegNext(Mux(mtSF, mtSFT, stDone.bits))
  val maSBad = RegNext(mtSF)
  val maSA   = RegNext(mtSFA)
  val maSM   = RegNext(mtSFM)
  val wbSV   = RegNext(maSV && !killed(maST), false.B)
  val wbST   = RegNext(maST)
  val wbSBad = RegNext(maSBad)
  val wbSA   = RegNext(maSA)
  val wbSM   = RegNext(maSM)
  rob.io.complete(nInt + 3).valid          := wbSV
  rob.io.complete(nInt + 3).bits.robTag    := wbST
  rob.io.complete(nInt + 3).bits.exception := wbSBad
  rob.io.complete(nInt + 3).bits.cause     := Mux(wbSM, Trap.StoreMisaligned.U, Trap.StoreAccess.U)
  rob.io.complete(nInt + 3).bits.tval      := wbSA

  // A load in MT without data this cycle missed. It stays in the LQ and completes on its own; its
  // dependents in the replay queue wait for it there (as RSD does for a running divide).
  val pendingLd = RegInit(0.U(c.physRegs.W))
  def prdBit(en: Bool, prd: UInt): UInt = Mux(en, UIntToOH(prd, c.physRegs), 0.U(c.physRegs.W))
  val allocClrMask = prf.io.allocClear.map(a => prdBit(a.valid, a.bits)).reduce(_ | _)
  val pendClr = allocClrMask | prdBit(ldResp.valid && ldResp.bits.hasRd, ldResp.bits.prd)
  val mtHit   = ldResp.valid && ldResp.bits.robTag === mtLdU.robTag
  val pendSet = prdBit(mtLdV && mtLdU.hasRd && !mtHit && !killed(mtLdU.robTag), mtLdU.prd)
  pendingLd              := (pendingLd & ~pendClr) | pendSet
  // A register newly popped from the free list cannot be a source of any live uop in the replay queue (D-150, checked below),
  // so `pendingNext` needs no `allocClear` mask (which depended on `dispReady` and the flush network).
  replayQ.io.pendingNext := pendingLd
  if (c.hpmCounters > 0) {
    val allocClrR = RegNext(allocClrMask, 0.U(c.physRegs.W))
    for (p <- 0 until nLanes) {
      val pop = replayQ.io.pop(p)
      val u   = pop.bits
      assert(!pop.valid || ((!u.hasRs1 || !allocClrR(u.prs1)) && (!u.hasRs2 || !allocClrR(u.prs2))),
        "a live replay uop read a physical register allocated in the last cycle")
    }
  }
  replayQ.io.pendSet.valid := mtLdV && mtLdU.hasRd && !mtHit && !killed(mtLdU.robTag)
  replayQ.io.pendSet.bits  := mtLdU.prd
  replayQ.io.pendClr.valid := ldResp.valid && ldResp.bits.hasRd
  replayQ.io.pendClr.bits  := ldResp.bits.prd
  replayQ.io.fenceIWait  := !flushMgr.io.complete

  val replayCount = RegInit(0.U(32.W))
  replayCount            := replayCount + PopCount(replayQ.io.push.map(_.valid))
  io.replayCountLoadMiss := replayCount

  // ---- Replays by cause: for each physical register, why it had no data the last time ----
  val whyChain = RegInit(0.U(c.physRegs.W)) // its producer is replayed
  val whyMiss  = RegInit(0.U(c.physRegs.W)) // its load missed the D$
  val whyLate  = RegInit(0.U(c.physRegs.W)) // its load got no data in MT, without a miss
  // A load in MT without data is looked up in the LQ in the next cycle, when the result of its D$ access is there. Its first
  // dependent is recorded for replay two cycles after that.
  val noData = RegNext(pendSet =/= 0.U, false.B)
  val noPrd  = RegNext(mtLdU.prd)
  lsq.io.askTag := RegNext(mtLdU.robTag)
  lsq.io.askIdx := RegNext(mtLdU.lsqIdx)
  val setMiss  = prdBit(noData && lsq.io.askMissed, noPrd)
  val setLate  = prdBit(noData && !lsq.io.askMissed, noPrd)
  val setChain = (0 until nLanes).map(p => prdBit(recV(p) && recU(p).hasRd, recU(p).prd)).reduce(_ | _)
  val whyClr   = prf.io.allocClear.map(a => prdBit(a.valid, a.bits)).reduce(_ | _)
  whyMiss  := (whyMiss & ~(whyClr | setLate | setChain)) | setMiss
  whyLate  := (whyLate & ~(whyClr | setMiss | setChain)) | setLate
  whyChain := (whyChain & ~(whyClr | setMiss | setLate)) | setChain
  val replayWhy = (0 until nLanes).map { p =>
    def has(why: UInt): Bool = (recBad1(p) && why(recU(p).prs1)) || (recBad2(p) && why(recU(p).prs2))
    val v       = replayQ.io.push(p).valid
    val operand = recBad1(p) || recBad2(p)
    val (miss, late) = (has(whyMiss), has(whyLate))
    assert(!(v && operand && !miss && !late && !has(whyChain)), "a replay without a cause")
    Seq(v && miss, v && !miss && late, v && operand && !miss && !late, v && !operand)
  }

  // ==== Complex pipe: mul EX1..EX3 then WB; the divider writes back when done (D-019) ====
  val pipeFlush = Wire(Valid(UInt(c.robTagBits.W)))
  pipeFlush.valid := flushValid
  pipeFlush.bits  := flushTag

  val cx = exU(CX)
  mul.io.in.valid                   := exV(CX) && exOk(CX) && !cx.isDivOp
  mul.io.in.bits.robTag             := cx.robTag
  mul.io.in.bits.prd                := cx.prd
  mul.io.in.bits.hasRd              := cx.hasRd
  mul.io.in.bits.op                 := cx.inst(13, 12)
  mul.io.in.bits.a                  := exA(CX)
  mul.io.in.bits.b                  := exB(CX)
  mul.io.flushTag                   := pipeFlush
  prf.io.write(nInt + 1).en                := mul.io.out.valid && mul.io.out.bits.hasRd
  prf.io.write(nInt + 1).addr              := mul.io.out.bits.prd
  prf.io.write(nInt + 1).data              := mul.io.out.bits.data
  rob.io.complete(nInt + 1).valid          := mul.io.out.valid
  rob.io.complete(nInt + 1).bits.robTag    := mul.io.out.bits.robTag
  rob.io.complete(nInt + 1).bits.exception := false.B
  rob.io.complete(nInt + 1).bits.cause     := 0.U
  rob.io.complete(nInt + 1).bits.tval      := 0.U

  // At most one divide exists between select and the divider (RSD reserves the divider at select).
  iq.io.divReady := div.io.req.ready && !replayQ.io.hasDiv &&
    !(isV(CX) && isDivCx) &&
    !Seq((rrV, rrU), (exV, exU), (recV, recU))
      .map { case (v, u) => v(CX) && u(CX).isDivOp }
      .reduce(_ || _)
  div.io.req.valid                  := exV(CX) && exOk(CX) && cx.isDivOp
  div.io.req.bits.robTag            := cx.robTag
  div.io.req.bits.prd               := cx.prd
  div.io.req.bits.hasRd             := cx.hasRd
  div.io.req.bits.op                := cx.inst(13, 12)
  div.io.req.bits.a                 := exA(CX)
  div.io.req.bits.b                 := exB(CX)
  div.io.flushTag                   := pipeFlush
  assert(!(div.io.req.valid && !div.io.req.ready), "a divide reached EX while the divider was busy")
  prf.io.write(nInt + 2).en                := div.io.resp.valid && div.io.resp.bits.hasRd
  prf.io.write(nInt + 2).addr              := div.io.resp.bits.prd
  prf.io.write(nInt + 2).data              := div.io.resp.bits.data
  rob.io.complete(nInt + 2).valid          := div.io.resp.valid
  rob.io.complete(nInt + 2).bits.robTag    := div.io.resp.bits.robTag
  rob.io.complete(nInt + 2).bits.exception := false.B
  rob.io.complete(nInt + 2).bits.cause     := 0.U
  rob.io.complete(nInt + 2).bits.tval      := 0.U

  // ==== RR: read the PRF, or take a result that is still in the pipe ====
  // Sources as RSD `BypassController` (D-020): int EX, int WB, mem MA, mem WB; none from complex.
  // (valid, prd, data). Only real data is offered, so a miss falls through to the PRF `valid` bit.
  val bypass: Seq[(Bool, UInt, UInt)] =
    (0 until nInt).map(p => (exWen(p), exU(p).prd, exData(p))) ++
      (0 until nInt).map(p => (wbV(p) && wbU(p).hasRd, wbU(p).prd, wbData(p))) ++
      Seq((maV && maR.hasRd, maR.prd, maData), (mwV && mwR.hasRd, mwR.prd, mwData))
  def operand(port: PrfReadPort, prs: UInt): (UInt, Bool) = {
    port.addr := prs
    val hit = VecInit(bypass.map { case (v, prd, _) => v && prd === prs && prs =/= 0.U })
    (Mux(hit.asUInt.orR, Mux1H(hit, bypass.map(_._3)), port.data), port.valid || hit.asUInt.orR)
  }
  for (p <- 0 until nLanes) {
    val u        = rrU(p)
    val (a, aOk) = operand(prf.io.read(2 * p), u.prs1)
    val (b, bOk) = operand(prf.io.read(2 * p + 1), u.prs2)
    exV(p) := rrV(p) && !killed(u.robTag)
    when(rrV(p)) { // clock-enabled so Vivado keeps FDRE flip-flops instead of packing rrU/exU into SRL16E (D-151)
      exU(p)  := u
      exA(p)  := a
      exB(p)  := b
      exOk1(p) := aOk
      exOk2(p) := bOk
      exOk(p) := (!u.hasRs1 || aOk) && (!u.hasRs2 || bOk)
    }
  }

  io.flushHit := VecInit(
    Seq(
      anyLane(p => isV(p) && killed(isTag(p))),
      anyLane(p => rrV(p) && killed(rrU(p).robTag)),
      anyLane(p => exV(p) && killed(exU(p).robTag)),
      (0 until nInt).map(p => wbV(p) && killed(wbU(p).robTag)).reduce(_ || _),
      mtLdV && killed(mtLdU.robTag),
      maV && killed(maR.robTag),
      mwV && killed(mwR.robTag),
      anyLane(p => recV(p) && killed(recU(p).robTag))
    ) ++ (0 until 4).map(s => feRedirect.valid && frontend.io.occupied(s)) :+
      (0 until c.renameWidth).map(i => dsV(i) && killed(dsU(i).robTag)).reduce(_ || _)
  ).asUInt

  // ---- CsrFile trap / retire / IRQ lines ----
  val nRetire = PopCount(VecInit(rob.io.commit.map(_.valid)).asUInt)
  csr.io.msip        := io.msip
  csr.io.mtip        := io.mtip
  csr.io.meip        := io.meip
  csr.io.time        := io.time
  csr.io.retired     := nRetire =/= 0.U && !takeTrap
  csr.io.retireCount := Mux(takeTrap, 0.U, nRetire)
  io.retireCount     := Mux(takeTrap, 0.U, nRetire)
  val trapEpc = Mux(takeIrq, frontend.io.nextPc, rob.io.trapPc)
  // mtval by cause, as T3 (T3-02): the pc, the instruction word, the address or target, or 0 (ecall, interrupt).
  val trapTval = Mux(
    takeIrq,
    0.U,
    MuxLookup(rob.io.trapCause, 0.U(32.W))(
      Seq(
        Trap.InstAccessFault.U -> rob.io.trapPc,
        Trap.Breakpoint.U      -> rob.io.trapPc,
        Trap.Illegal.U         -> rob.io.trapInst,
        Trap.InstMisaligned.U  -> rob.io.trapTval,
        Trap.LoadMisaligned.U  -> rob.io.trapTval,
        Trap.LoadAccessFault.U -> rob.io.trapTval,
        Trap.StoreAccess.U     -> rob.io.trapTval,
        Trap.StoreMisaligned.U -> rob.io.trapTval
      )
    )
  )

  csr.io.trap.exception := takeExcTrap
  csr.io.trap.interrupt := takeIrq
  csr.io.trap.cause     := rob.io.trapCause
  csr.io.trap.irqCause  := irqCause
  csr.io.trap.epc       := trapEpc
  csr.io.trap.tval      := trapTval

  csr.io.events := io.events

  // ---- cycle accounting: raw conditions, no priority ----
  val cs     = io.cycleState
  val refill = RegInit(false.B) // nothing renamed since the last flush
  when(flushValid) { refill := true.B }.elsewhen(cs.renamed =/= 0.U)(refill := false.B)
  val headInst = rob.io.trapInst
  val headMulDiv = headInst(6, 0) === "h33".U && headInst(31, 25) === 1.U
  cs.renamed   := PopCount(rob.io.enq.map(_.valid))
  cs.headKind  := Mux(headInst(6, 0) === "h03".U, 1.U, Mux(headMulDiv, Mux(headInst(14), 2.U, 3.U), 0.U))
  cs.headValid := rob.io.headValid
  cs.headBusy  := rob.io.headBusy
  cs.headMiss  := lsq.io.headMiss
  cs.headDev   := lsq.io.headDev
  cs.serial    := serStall || (rob.io.headValid && rob.io.headSerialize)
  cs.trap      := takeTrap || takeRefetch || mretRedir || fiValid
  cs.robFull   := rob.io.count > (c.robEntries - c.renameWidth).U
  cs.iqFull    := !iqRoom && !iq.io.renameHold
  cs.lqFull    := lsq.io.lqFull
  cs.sqFull    := lsq.io.sqFull
  cs.noReg     := frontend.io.rnNoReg
  cs.iqReturn  := iq.io.renameHold
  cs.walk      := rob.io.walkBusy
  cs.rnHas     := frontend.io.occupied(3)
  cs.refill    := flushValid || refill
  cs.icMiss    := icBusy
  cs.intLeft   := iq.io.intLeft
  cs.intIdle   := !(0 until nInt).map(p => iq.io.issue(p).valid).reduce(_ && _)
  cs.loadLeft  := iq.io.loadLeft
  cs.retireMore := rob.io.retireMore

  // ---- events ----
  val ev = io.events
  ev.foreach(_ := 0.U)
  def event(name: String, n: UInt): Unit = ev(CoreEvents.id(name)) := n
  val part = Module(new CyclePartition)
  part.io.state     := cs
  part.io.committed := nRetire =/= 0.U
  CoreEvents.partition.zip(part.io.events).foreach { case (name, e) => event(name, e) }
  event("commit_cycle", nRetire =/= 0.U)
  event("commit_below_width", nRetire =/= 0.U && nRetire < c.commitWidth.U)
  Seq("replay_load_miss", "replay_load_late", "replay_chain", "replay_fencei").zipWithIndex.foreach { case (name, k) =>
    event(name, PopCount(replayWhy.map(_(k))))
  }
  val cmInst   = rob.io.commit.map(_.bits.inst)
  val cmCond   = cmInst.map(_(6, 0) === "h63".U)
  def link(r: UInt): Bool = r === 1.U || r === 5.U
  val cmReturn = cmInst.map(i => i(6, 0) === "h67".U && link(i(19, 15)) && i(11, 7) === 0.U)
  val execMisp = rob.io.commitMisp
  event("misp_cond", PopCount(execMisp.zip(cmCond).map { case (m, b) => m && b }))
  event("misp_ras", PopCount(execMisp.zip(cmReturn).map { case (m, r) => m && r }))
  event("misp_btb", PopCount((0 until c.commitWidth).map { i =>
    rob.io.commitBtbMisp(i) || (execMisp(i) && !cmCond(i) && !cmReturn(i))
  }))
  event("icache_miss", io.icMiss)
  event("dcache_miss", io.dcMiss +& stMissStart)
  event("mshrs_busy", mshrsBusy)
  event("order_violation", violValid)
  event("load_forwarded", lsq.io.forwarded)

  if (c.pipeLog) {
    val cycle = RegInit(0.U(32.W))
    cycle := cycle + 1.U
    def log(stage: String, v: Bool, tag: UInt): Unit = when(v) { printf(cf"PL $cycle%d ${stage}%s $tag%d\n") }
    for (i <- 0 until c.renameWidth) {
      when(rob.io.enq(i).valid) { printf(cf"PL $cycle%d EN $i%d ${rob.io.enqTags(i)}%d\n") }
      log("Ds", dsV(i), dsU(i).robTag)
    }
    for (p <- 0 until nLanes) {
      log("Is", isV(p), isTag(p))
      log("Rr", rrV(p), rrU(p).robTag)
      log("X", exV(p), exU(p).robTag)
      log("Rp", recV(p), recU(p).robTag)
    }
    log("Mt", mtLdV || mtSerV || mtFltV || mtRefV, mtLdU.robTag)
    log("Mt", stDone.valid || mtSF, Mux(mtSF, mtSFT, stDone.bits))
    log("Ma", maV, maR.robTag)
    log("Ma", maSV, maST)
    rob.io.complete.foreach(w => log("Wb", w.valid, w.bits.robTag))
    rob.io.commit.foreach(w => log("Cm", w.valid, w.bits.robTag))
    when(flushValid) { printf(cf"PL $cycle%d FL $flushTag%d ${rob.io.trapDrop}%d\n") }
  }

  io.recoveryBusy := recovery.io.busy
  io.lastPenalty  := recovery.io.lastPenalty
  io.penaltyValid := recovery.io.penaltyValid
  io.trapValid    := takeTrap
  io.mcycle       := csr.io.mcycle_value
  io.minstret     := csr.io.minstret_value
  io.handlerPc    := csr.io.trap.handler_pc
  io.irqValid     := csr.io.irq.valid

  for (i <- 0 until c.commitWidth) {
    val cm = rob.io.commit(i)
    val st = lsq.io.commitStore(i)
    prf.io.read(2 * nLanes + i).addr := cm.bits.prd
    io.commitPc(i).valid    := cm.valid
    io.commitPc(i).bits     := cm.bits.pc
    io.commitTrace(i).valid      := cm.valid
    io.commitTrace(i).bits.pc    := cm.bits.pc
    io.commitTrace(i).bits.inst  := cm.bits.inst
    io.commitTrace(i).bits.rd    := cm.bits.lrd
    io.commitTrace(i).bits.rdVal := Mux(cm.bits.lrd =/= 0.U, prf.io.read(2 * nLanes + i).data, 0.U)
    io.commitTrace(i).bits.mem.valid      := st.valid
    io.commitTrace(i).bits.mem.bits.addr  := st.bits.addr
    io.commitTrace(i).bits.mem.bits.write := true.B
    io.commitTrace(i).bits.mem.bits.bytes := st.bits.bytes
    io.commitTrace(i).bits.mem.bits.data  := st.bits.data
  }
  io.commitOk := rob.io.commit.map(_.valid).reduce(_ || _)

  // Trap does not retire: separate Valid beside commit slots (Lab TrapRetire.trap).
  io.trapTrace.valid           := takeTrap
  io.trapTrace.bits.pc         := trapEpc
  io.trapTrace.bits.inst       := Mux(takeIrq, 0.U, rob.io.trapInst)
  io.trapTrace.bits.nextPc     := csr.io.trap.handler_pc
  io.trapTrace.bits.cause := Mux(takeIrq, irqMcause, rob.io.trapCause.pad(32))
  io.trapTrace.bits.tval       := trapTval
  io.trapTrace.bits.interrupt  := takeIrq
}

class CoreTop(
    conf: CoreConfig = CoreConfig.RsdMatched,
    imemWords: Option[Seq[BigInt]] = None
) extends Module {
  implicit val c: CoreConfig = conf
  val io = IO(new Bundle {
    val active   = Input(Bool())
    val commitOk = Output(Bool())
  })
  val core = Module(new Core(conf, imemWords))
  core.io.hartId                  := 0.U
  core.io.active                  := io.active
  core.io.redirect.valid          := false.B
  core.io.redirect.target         := 0.U
  core.io.stall                   := false.B
  core.io.msip                    := false.B
  core.io.mtip                    := false.B
  core.io.meip                    := false.B
  core.io.recoveryStart.valid     := false.B
  core.io.recoveryStart.bits.target := 0.U
  core.io.recoveryStart.bits.gh   := 0.U
  core.io.recoveryStart.bits.ras  := 0.U.asTypeOf(new RasSnapshot)
  core.io.recoveryStart.bits.youngerCount := 0.U
  core.io.recoveryUndoIn.foreach(_ := 0.U.asTypeOf(new UndoRecord))
  core.io.time           := 0.U
  core.io.memInit.valid  := false.B
  core.io.memInit.bits   := 0.U.asTypeOf(new MemInit)
  core.io.dev.req.ready  := true.B // no devices here: writes are dropped, and a device read never answers
  core.io.dev.resp.valid := false.B
  core.io.dev.resp.bits  := 0.U
  io.commitOk := core.io.commitOk
}
