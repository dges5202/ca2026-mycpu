// SPDX-License-Identifier: MIT
package ooo.config

import chisel3.util.log2Ceil

/** All structure sizes for the OoO core. Widths and derived tag widths come from these. */
case class CoreConfig(
    // Boot
    resetPc: BigInt = 0x1000,
    // Widths
    fetchWidth: Int = 2,
    renameWidth: Int = 2,
    commitWidth: Int = 2,
    intIssueWidth: Int = 2,
    complexIssueWidth: Int = 1,
    loadIssueWidth: Int = 1,
    storeIssueWidth: Int = 1,
    // Windows
    robEntries: Int = 64,
    iqEntries: Int = 16,
    iqReturnWidth: Int = 2, // flushed entries that return to the free list per cycle; rename waits for all (RSD, D-088)
    iqRenameHold: Boolean = true, // false: rename does not wait for the return, only for free entries (D-146)
    lqEntries: Int = 16,
    sqEntries: Int = 16,
    physRegs: Int = 64,
    archRegs: Int = 32,
    replayEntries: Int = 20,
    // A load answers two cycles after EX instead of one: the SQ forwarding check and the D$ hit are registered before the
    // answer (D-124). Every load's data comes a cycle later. Needs the D$.
    deepLoad: Boolean = false,
    // Two speeds for a load (D-125): it answers in MT only on a D$ hit (the SQ bytes are put over the line in MA, as
    // before); one that missed but found every byte in the SQ answers a cycle later. So the SQ check is not on the path
    // of the answer. Needs the D$.
    fwdOnHit: Boolean = false,
    // The load that asks the D$ is chosen a cycle ahead (D-125): the one whose address came in the last cycle if it may
    // start, else the one picked in the last cycle from those that could start then, with their addresses in registers.
    pickAhead: Boolean = false,
    /** The load that reads the D$ comes from registers only (D-138): the one that executed in the last cycle, or one
      * chosen from the LQ in the last cycle; nothing of the LQ entries is between them and the D$. Needs one load lane
      * and the D$ (otherwise off). */
    loadFromReg: Boolean = true,
    // The LSQ reports an ordering violation from MA instead of MT: the compares are registered, the search for the oldest
    // violating load is in the next cycle, and the core takes it a stage later, so it is acted on in the same cycle.
    violLate: Boolean = true,
    // A register between the core's device port and the devices (one more cycle for a device access).
    devReqRegister: Boolean = true, // D-136: on by default (a device access takes a cycle more)
    // Front end
    // Stages from next-PC to rename: NP, IF, PD, ID, RN as RSD (ADR-0008). Each one more is an empty stage between IF and
    // PD, and adds one cycle to every refill of the front end.
    frontEndStages: Int = 5,
    fetchMaxLines: Int = 1, // I$ lines one fetch may span; 1 = never crosses a line (RSD)
    fetchWayCases: Boolean = false, // fetch slots for each I$ way case, I$ range check per early address (D-153, D-154)
    // Branch prediction (RSD-matched defaults; improvements are other named configs)
    predictor: String = "gshare", // "gshare" | "tage"
    phtEntries: Int = 2048,
    historyBits: Int = 10, // gshare: phtIdxBits - 1; TAGE: at least the longest of `tageHist`
    // TAGE: a base table of 2-bit counters and tagged tables of valid + useful + 3-bit counter + tag
    tageBaseEntries: Int = 512,
    tageEntries: Seq[Int] = Seq(128, 64, 64),
    tageHist: Seq[Int] = Seq(5, 15, 44),
    tageTagBits: Int = 7,
    btbEntries: Int = 1024,
    btbTagBits: Int = 4,    // RSD partial tag
    btbTargetBits: Int = 13, // target bits [14:2] stored (RSD); higher bits from lookup PC
    rasEntries: Int = 4,
    rasRestore: Boolean = true, // D-012 / D-027 intentional vs RSD
    gateUncondByPht: Boolean = true, // jal/jalr/ret with a BTB hit are predicted taken only if the PHT says taken, as RSD (D-098)
    /** A trap or refetch at the ROB head flushes a cycle after it is seen (D-136). */
    lateTrap: Boolean = true,
    // RSD `Gshare`: the history restored at an EX mispredict is shifted again by the group in IF in the
    // recovery cycle (RSD restores at WB and redirects fetch one cycle later) (D-098)
    ghShiftOnRestore: Boolean = true,
    // RSD `Gshare`: every slot of the fetch line shifts the history, also one after a predicted-taken jump
    // (only a predicted-taken conditional branch stops it) (D-098)
    ghShiftAfterJump: Boolean = true,
    // Each slot of a fetch group is looked up with the history that includes the conditional branches before it in the
    // group (they are predicted not taken, or the slot would not be used). false: the whole group uses the history from
    // before the group, as RSD.
    ghPerSlot: Boolean = false,
    // gshare training adds to the counter that is in the table now. false: to the one read at fetch, as RSD, so that of
    // several branches in flight on one counter only the last one counts.
    phtTrainCurrent: Boolean = false,
    // Schedule
    selectPolicy: String = "rsdInterleaved", // "rsdInterleaved" | "oldestInterleaved" | "oldestFirst" (D-140)
    bypassComplex: Boolean = false,
    // Mem dep
    mdpEntries: Int = 1024,
    // Caches
    idealCaches: Boolean = false, // true: IdealICache and IdealDMem (no misses, no main memory); for unit tests
    icacheBytes: Int = 4096,
    icacheWays: Int = 2,
    icacheLineBytes: Int = 8,
    dcacheBytes: Int = 4096,
    dcacheWays: Int = 2,
    dcacheLineBytes: Int = 8,
    dcacheMshrs: Int = 2,
    // Mul / div
    mulStages: Int = 3,
    divEarlyOut: Boolean = true, // early-termination divider (D-059, D-083); false: T2's (D-081)
    // Counters
    hpmCounters: Int = 29, // mhpmcounter3 and on (D-116); 0 for synthesis, as the spec asks
    // Print what every stage holds in every cycle, for scripts/kanata.py (simulation only)
    pipeLog: Boolean = false,
    // Naming
    name: String = "default"
) {
  require(fetchWidth >= 1 && renameWidth >= 1 && commitWidth >= 1)
  require(renameWidth == fetchWidth, "the stages from fetch to rename hold one group each")
  require(frontEndStages >= 5, "NP, IF, PD, ID and RN each need a stage")
  require(robEntries >= 2 && iqEntries >= 1 && physRegs > archRegs)
  require(predictor == "gshare" || predictor == "tage")
  if (predictor == "tage") {
    require(tageEntries.size == tageHist.size && tageEntries.size <= 3) // the provider number takes 2 bits
    require(historyBits >= tageHist.max)
  }
  require(selectPolicy == "rsdInterleaved" || selectPolicy == "oldestInterleaved" || selectPolicy == "oldestFirst")

  /** Issue lanes, in this order: int, complex, load, store (RSD `ISSUE_WIDTH`). */
  def issueWidth: Int  = intIssueWidth + complexIssueWidth + loadIssueWidth + storeIssueWidth
  def complexLane: Int = intIssueWidth
  def loadLane: Int    = complexLane + complexIssueWidth
  def storeLane: Int   = loadLane + loadIssueWidth

  def robTagBits: Int = log2Ceil(robEntries) + 1 // wrap bit (D-021)
  def iqTagBits: Int  = log2Ceil(iqEntries)
  def lqTagBits: Int  = log2Ceil(lqEntries) + 1
  def sqTagBits: Int  = log2Ceil(sqEntries) + 1
  def prfIdxBits: Int = log2Ceil(physRegs)
  /** The entry of a load in the LQ or of a store in the SQ, carried with the op (D-135). */
  def lsqIdxBits: Int = log2Ceil(lqEntries max sqEntries)
  def phtIdxBits: Int = log2Ceil(phtEntries)
  /** Bits of the direction predictor's tables (spec: counters, tags, useful bits; TAGE's valid bits count too). */
  def directionBits: Int =
    if (predictor == "gshare") phtEntries * 2 else tageBaseEntries * 2 + tageEntries.sum * (5 + tageTagBits)
  def btbIdxBits: Int = log2Ceil(btbEntries)
  def wordsPerLine: Int = icacheLineBytes / 4
  def lineOffsetBits: Int = log2Ceil(icacheLineBytes)
}

object CoreConfig {

  /** RSD v1.2.0 freeze-matched sizes ([docs/02-rsd-matched-params.md]). Intentional differs:
    * CAM wakeup (D-009), RAS restore (D-012).
    */
  val RsdMatched: CoreConfig = CoreConfig(name = "RsdMatched")

  /** M7: `RsdMatched` with TAGE in place of gshare, at the same 4096 bits (D-041 layout, D-048 rules). From D-147 rename
    * does not wait for the issue queue's return in `Tage` and every configuration built on it. */
  val Tage: CoreConfig = RsdMatched.copy(name = "Tage", predictor = "tage", historyBits = 44, iqRenameHold = false)

  /** `Tage` with 8-bit tags, the size tried on RSD in D-048: 4352 bits. */
  val TageTag8: CoreConfig = Tage.copy(name = "TageTag8", tageTagBits = 8)

  /** `Tage`, with jumps that hit the BTB always predicted taken: TAGE is not trained by jumps. */
  val TageNoGate: CoreConfig = Tage.copy(name = "TageNoGate", gateUncondByPht = false)

  /** M7: `RsdMatched` with fetch across lines, at most 2 lines a cycle (D-109). */
  val CrossLine: CoreConfig = RsdMatched.copy(name = "CrossLine", fetchMaxLines = 2)

  /** Both changes, to see whether their gains add up. */
  val TageCrossLine: CoreConfig = Tage.copy(name = "TageCrossLine", fetchMaxLines = 2)

  private def window(c: CoreConfig, name: String, ret: Int): CoreConfig =
    c.copy(name = name, robEntries = 128, iqEntries = 32, lqEntries = 32, sqEntries = 32, physRegs = 128, iqReturnWidth = ret)

  /** M7: `RsdMatched` with a window twice as large (D-110). */
  val Window: CoreConfig = window(RsdMatched, "Window", 2)

  /** `Window`, and the flushed issue-queue entries return in as many cycles as in `RsdMatched` (4 a cycle, not 2). */
  val WindowRet4: CoreConfig = window(RsdMatched, "WindowRet4", 4)

  /** The same on top of TAGE and fetch across lines. */
  val TageCrossWindow: CoreConfig     = window(TageCrossLine, "TageCrossWindow", 2)
  val TageCrossWindowRet4: CoreConfig = window(TageCrossLine, "TageCrossWindowRet4", 4)

  private def width4(c: CoreConfig, name: String, alus: Int = 3): CoreConfig =
    c.copy(name = name, fetchWidth = 4, renameWidth = 4, commitWidth = 4, intIssueWidth = alus, fetchMaxLines = 2)

  /** M7: `RsdMatched`, 4 wide from fetch to commit, with 3 int ALUs (D-112). A 4-wide fetch has to cross lines. */
  val Width4: CoreConfig = width4(RsdMatched, "Width4")

  /** The same on top of TAGE; with 4 int ALUs; with the larger window (all four changes). */
  val TageWidth4: CoreConfig       = width4(TageCrossLine, "TageWidth4")
  val TageWidth4Alu4: CoreConfig   = width4(TageCrossLine, "TageWidth4Alu4", 4)
  val TageWidth4Window: CoreConfig = width4(TageCrossWindowRet4, "TageWidth4Window")

  /** Experiment: the same configurations with `ghPerSlot`. */
  val perSlot: Seq[CoreConfig] =
    Seq(RsdMatched, CrossLine, TageCrossLine, Width4, TageWidth4, TageWidth4Alu4, TageWidth4Window)
      .map(c => c.copy(name = c.name + "Slot", ghPerSlot = true))

  /** Everything: TAGE, 4 wide with 4 int ALUs (D-114), per-slot history (D-113) and the larger window (D-110). */
  val TageWidth4Alu4SlotWindow: CoreConfig =
    TageWidth4Window.copy(name = "TageWidth4Alu4SlotWindow", intIssueWidth = TageWidth4Alu4.intIssueWidth, ghPerSlot = true)

  /** Experiment: the best configuration 3 wide from fetch to commit, with 3 int ALUs (to fit the xc7z020). */
  val TageWidth3Alu3Slot: CoreConfig =
    TageWidth4Alu4.copy(name = "TageWidth3Alu3Slot", fetchWidth = 3, renameWidth = 3, commitWidth = 3, intIssueWidth = 3, ghPerSlot = true,
      fetchWayCases = true)
  /** With the deeper load pipeline (D-124). */
  val TageWidth3Alu3SlotDL: CoreConfig = TageWidth3Alu3Slot.copy(name = "TageWidth3Alu3SlotDL", deepLoad = true)
  val RsdMatchedDL: CoreConfig         = RsdMatched.copy(name = "RsdMatchedDL", deepLoad = true)
  /** With the two-speed load (D-125). */
  val TageWidth3Alu3SlotFH: CoreConfig =
    TageWidth3Alu3Slot.copy(name = "TageWidth3Alu3SlotFH", fwdOnHit = true, pickAhead = true, devReqRegister = true)
  val RsdMatchedFH: CoreConfig = RsdMatched.copy(name = "RsdMatchedFH", fwdOnHit = true, pickAhead = true, devReqRegister = true)

  /** Experiment: `Width4` with `phtTrainCurrent`, and with both. */
  val trainCurrent: Seq[CoreConfig] = Seq(
    Width4.copy(name = "Width4Train", phtTrainCurrent = true),
    Width4.copy(name = "Width4SlotTrain", ghPerSlot = true, phtTrainCurrent = true))

  /** D-141: the two oldest-first selects (D-140) on the 2-wide and the best configuration, and on `Tage` (D-152).
    * `Oldest`: the oldest of each interleaved group; `OldestFirst`: the oldest of the class, then the next oldest.
    */
  val oldestSelect: Seq[CoreConfig] =
    for (b <- Seq(RsdMatched, Tage, TageWidth3Alu3Slot); (p, s) <- Seq("oldestInterleaved" -> "Oldest", "oldestFirst" -> "OldestFirst"))
      yield b.copy(name = b.name + s, selectPolicy = p)

  /** D-146: what the wait for the IQ's return after a flush costs. `Ret4`, `Ret8`: entries return 4 or 8 a cycle (RSD: 2);
    * `NoHold`: rename does not wait for the return; `Iq32Ret8`: 32 entries that return in as many cycles as 16 do with 4. */
  val iqReturn: Seq[CoreConfig] =
    for (b <- Seq(RsdMatched, TageWidth3Alu3Slot); (s, f) <- Seq[(String, CoreConfig => CoreConfig)](
      "Ret4" -> (_.copy(iqReturnWidth = 4)), "Ret8" -> (_.copy(iqReturnWidth = 8)), "NoHold" -> (_.copy(iqRenameHold = false))))
      yield f(b).copy(name = b.name + s)
  val tage3Iq32Ret8: CoreConfig =
    TageWidth3Alu3Slot.copy(name = "TageWidth3Alu3SlotIq32Ret8", iqEntries = 32, iqReturnWidth = 8)

  /** Configurations that can be built by name (`scripts/build-bench-sim.sh`). */
  val named: Map[String, CoreConfig] =
    Seq(RsdMatched, Tage, TageTag8, TageNoGate, CrossLine, TageCrossLine, Window, WindowRet4, TageCrossWindow, TageCrossWindowRet4,
      Width4, TageWidth4, TageWidth4Alu4, TageWidth4Window).concat(perSlot).concat(trainCurrent).concat(Seq(TageWidth4Alu4SlotWindow, TageWidth3Alu3Slot, TageWidth3Alu3SlotDL, RsdMatchedDL, TageWidth3Alu3SlotFH, RsdMatchedFH)).concat(oldestSelect).concat(iqReturn).concat(Seq(tage3Iq32Ret8)).map(c => c.name -> c).toMap
}
