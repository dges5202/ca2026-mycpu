# 09 — Module Specification & Timing Inventory (Living Document)

> **Maintenance rule (D-057):** Every time a new RTL module is added under `src/main/scala/ooo/`, or an existing module's architecture, I/O, or cycle latency changes, **update this file in the same commit**.

## 1. Top-Level Pipeline & Cycle Latency Summary (`Core`)

Current implemented path (`CoreConfig.RsdMatched`: 2-wide fetch/rename/issue/commit, ROB 64, IQ 16, PRF 64):

| Stage | Modules | Latency | Notes |
|---|---|---|---|
| **IF** (Fetch) | `Fetch`, `IdealICache` | **1 cycle** (0-cycle ideal I$ + 1-cycle fetch buffer) | Line-based, no cross-line (`fetchCrossLine=false`), drops in-flight on redirect |
| **ID + BP + Ren** | `BranchPredictor`, `Decode`, `DecodeRedirect`, `RenameStage` | **0 cycles** (combinational from `Fetch.deq` to `Frontend.out`) | 2-wide decode, RAS push/pop, decode-time jal/RAS redirect, intra-group RAT bypass |
| **Disp** (Dispatch) | `Rob.enq`, `IssueQueue.enq`, `Lsq.storeEnq/loadEnq`, `PhysicalRegFile.allocClear`, dependence-predictor read | **1 cycle** (registered into ROB & IQ on clock edge) | Stalls frontend if `!rob.enqReady \|\| !iq.enqReady \|\| exMispValid` |
| **IS + RF + EX + WB** | `IssueQueue.issue`, `PhysicalRegFile.read`, `IntAlu`, `MulUnit` (3 cycles), `Divider` (2..34 cycles), `Lsq`, `PhysicalRegFile.write`, `Rob.complete` | **1 cycle** ALU; **2 cycles** Store (issue → SQ apply / ROB complete); Load: dependents issue **1 cycle** after the load (speculative wakeup + load-port bypass, D-078) | 2-wide IntALU + AGU; 5 PRF write ports (2 ALU + 1 Load + 1 Mul on port 3 + 1 Div on port 4, D-061); `PRF.bypass=false` in `Core` except the load port; RV32M issues only on port 0 (D-060) |
| **CM** (Commit) | `Rob.commit`, `FreeList.free`, `CommitMap`, `CsrFile` | **1 cycle** (in-order up to 2/cycle) | Exception between slots commits older only; serialize runs solo at head; CSR/`mret`/`wfi`/fence execute at issue-when-head (D-075) |
| **Recovery** | `Rob` reverse-walk (`undoOut`) + `Frontend.redirect` + GH/RAS restore | **1 + ceil(younger / renameWidth) cycles** | EX mispredict → RAS/GH restore (D-073); trap/IRQ → `handler_pc` + `trapDrop` + flush younger (D-075); `bpUpd*` still tied off |

**Minimum fetch-to-commit latency (empty pipe, 1 instruction):** ~3 cycles (IF → Disp → EX/WB → CM).  
**Back-to-back dependent ALU latency:** 1 cycle (writeback sets `PRF.readyMask` on clock edge; consumer wakes and issues next cycle).

---

## 2. Config & Common (`ooo.config`, `ooo.common`)

### `CoreConfig` (`src/main/scala/ooo/config/CoreConfig.scala`)
- **Role:** Single source of truth for all microarchitectural parameters.
- **Named configs:**
  - `CoreConfig.RsdMatched`: `resetPc=0x1000`, `fetchWidth=2`, `renameWidth=2`, `commitWidth=2`, `robEntries=64`, `iqEntries=16`, `physRegs=64`, `archRegs=32`, `gshareEntries=2048`, `historyBits=10`, `btbEntries=1024`, `btbTagBits=4`, `btbTargetBits=13`, `rasEntries=4`, `rasRestore=true`, `icacheLineBytes=8` (2 words/line).
  - `CoreConfig.BestIpc`: parameterized wider/TAGE target (reserved for M7).
- **Derived widths:** `robIdxBits`, `robTagBits = robIdxBits + 1` (wrap bit, D-021), `prfIdxBits`, `wordsPerLine`, `lineOffsetBits`.

### `Bundles` / `MemPort` / `MemMap` / `AgeTag` (`src/main/scala/ooo/common/`)
- `FetchedInst`: `pc(32)`, `inst(32)`, `fault(1)`.
- `MicroOp`: decoded + renamed fields (`valid`, `pc`, `inst`, `fault`, `lrs1/lrs2/lrd`, `hasRs1/hasRs2/hasRd`, `serialize`, `exception`/`cause`, `isBranch/isJal/isJalr/isCall/isReturn`, `isCsr`/`isMret`/`isWfi`/`isFence`, `jalTarget`, `predTaken/predTarget/predValid`, `ghSnap`, `rasSnap`, `robTag`, `prs1/prs2/prd/stalePrd`, `isComplex`, `isDivOp`).
- `Redirect`: `valid(1)`, `target(32)`.
- `UndoRecord`: `valid(1)`, `lrd(5)`, `stalePrd(prfIdxBits)`, `prd(prfIdxBits)`.
- `CommitRecord`: `valid(1)`, `pc(32)`, `inst(32)`, `robTag(robTagBits)`, `lrd(5)`, `prd(prfIdxBits)`, `freeStale(1)`, `stalePrd(prfIdxBits)`.
- `CommitTrace` / `TrapTrace` (in `Core.scala`): commit = `pc`/`inst`/`rd`/`rdVal` + optional `mem{addr,write,bytes,data}`; trap = Valid `pc`/`inst`/`nextPc`/`cause`/`tval`/`interrupt` (does not retire).
- Issue classes (RSD-matched, M4): 2 int ALU, 1 complex (mul/div on port 0), 1 load + 1 store (AGU on the two issue ports).
- `LineMemPort(lineBytes)`: `req: Decoupled(addr)`, `resp: Valid(data, fault)`.
- `MemMap` (D-076): Lab/D12 MMIO bases (`clint`/`uart`/`simCtrl`/`ram`); D12 default register offsets.
- `AgeTag`: wrap-bit age comparison (`apply`, `wrapBit`, `index`, `isOlder`, `isYoungerOrEq`). Combinational (0 cycles).

### `Axi4Lite` (`src/main/scala/ooo/soc/Axi4Lite.scala`) — M5 seed (D-076)
- **Role:** AXI4-Lite channel bundles + `Axi4LiteIO` (from Lab T5). Master/Xbar/Ram/MemPortSlave still in `vendor/` until adapted to `ooo.common.MemPort`.
- **Cycle / Latency:** N/A (interface types only in sbt today).

---

## 3. Front End (`ooo.frontend`)

### `IdealICache` (`src/main/scala/ooo/frontend/IdealICache.scala`)
- **Role:** Combinational word-ROM instruction cache model for early verification (M2–M3).
- **I/O:** Flipped `LineMemPort(c.icacheLineBytes)`.
- **Cycle / Latency:** **0 cycles** (combinational response on `req.fire`). Returns `fault=true` if `lineAddr < base` or out of range.

### `Fetch` (`src/main/scala/ooo/frontend/Fetch.scala`)
- **Role:** Line-based fetch unit (`depth=2` outstanding requests, no cross-line fetch). Packs up to `fetchWidth` words from one cache line; kills younger slots after a predicted-taken branch; drops in-flight responses on redirect.
- **I/O:**
  - `imem`: `LineMemPort(c.icacheLineBytes)`
  - `active`: `Input(Bool)`
  - `redirect`: `Input(Redirect)`
  - `predTaken`: `Input(Vec(fetchWidth, Bool))`, `predTarget`: `Input(Vec(fetchWidth, UInt(32)))`
  - `deq`: `Decoupled(Vec(fetchWidth, Valid(FetchedInst)))`
- **Cycle / Latency:** **1 cycle** (latches line into `bufValid/bufData/bufPc`; advances `pc` on `deq.fire` using combinational `deqNextPc`).

### `Decode` (`src/main/scala/ooo/frontend/Decode.scala`)
- **Role:** Combinational RV32IM decoder + J-imm + call/return heuristics + system classify (D-075): `ecall`/`ebreak` → `exception`+cause; `isCsr`/`isMret`/`isWfi`/`isFence` + `serialize`.
- **I/O:** `in: Input(Valid(FetchedInst))` → `out: Output(MicroOp)`.
- **Cycle / Latency:** **0 cycles** (combinational).

### `Gshare` / `Btb` / `Ras` / `BpTables` / `BranchPredictor` (`src/main/scala/ooo/frontend/`)
- **Role:**
  - `BpTables`: shared 2048-entry 2-bit PHT (`idx = Cat(pc(12,3) ^ gh, pc(2))`), 10-bit GH register, 1024-entry BTB (4-bit tag, 13-bit target) with `fetchWidth` combinational read ports and 1 update port.
  - `Ras`: 4-entry return address stack with full `RasSnapshot` save/restore (`c.rasRestore`, D-012/D-027).
  - `BranchPredictor`: wraps `BpTables` + `Ras`; speculatively updates GH on oldest conditional hit.
- **I/O (`BranchPredictor`):**
  - Lookup: `lookupEn(fetchWidth)`, `lookupPc(fetchWidth)` → `predTaken`, `predTarget`, `predValid`, `ghSnap`, `rasSnap`, `rasPeek`.
  - Speculative RAS: `rasPush(Valid(UInt(32)))`, `rasPop(Bool)`.
  - Update / Restore: `updValid/updPc/updTarget/updTaken/updIsCond/updPhtIdx/updPhtPrev`, `ghRestore`, `rasRestore`.
- **Cycle / Latency:** **0 cycles** lookup (combinational); **1 cycle** state update (registered PHT/BTB/GH/RAS).

### `DecodeRedirect` (`src/main/scala/ooo/frontend/DecodeRedirect.scala`)
- **Role:** Decode-time branch correction for `jal` target mismatch, `return` (RAS peek) mismatch, and false BTB hit on non-control instructions (excludes `isReturn`). Kills younger slots in the same fetch group. An unpredicted `jalr` (`isJalr && !predTaken`) blocks younger slots: they neither redirect nor rename, because their path is wrong until EX resolves the `jalr` (D-066, provisional).
- **I/O:** `in: Vec(fetchWidth, MicroOp)`, `fire: Bool`, `rasPeek: UInt(32)` → `out: Vec(fetchWidth, MicroOp)`, `redirect: Redirect`.
- **Cycle / Latency:** **0 cycles** (combinational).

### `Frontend` (`src/main/scala/ooo/frontend/Frontend.scala`)
- **Role:** Top-level front-end wrapper connecting `Fetch` → `BranchPredictor` → `Decode` × `fetchWidth` → `DecodeRedirect` → `RenameStage`.
- **I/O:** `imem`, `active`, `redirect`, `stall`, `undo(renameWidth)`, `commit(commitWidth)`, BP update/restore ports → `out: Vec(renameWidth, MicroOp)`.
- **Cycle / Latency:** **1 cycle** (`Fetch` register stage; decode/redirect/rename are combinational into dispatch).
- **Notes (D-073):** each renamed uop carries `rasSnap` from `BranchPredictor` (same timing as `ghSnap`). Speculative RAS push/pop uses the **oldest surviving** call/return in the fetch group (slot 0 or slot 1), not only slot 0.

---

## 4. Rename (`ooo.rename`)

### `FreeList` (`src/main/scala/ooo/rename/FreeList.scala`)
- **Role:** Bitmask free list for physical registers `32..(physRegs-1)` (`p0..p31` initially mapped to `x0..x31`).
- **I/O:** `allocReq(renameWidth)`, `commit(Bool)` → `allocPrd(renameWidth)`, `allocOk(Bool)`; `freeFire/freePrd(commitWidth)`; `restorePush(renameWidth)`.
- **Cycle / Latency:** **0 cycles** allocation preview; **1 cycle** state update on `commit` / `freeFire` / `restorePush`.

### `RenameMap` (`src/main/scala/ooo/rename/RenameMap.scala`)
- **Role:** 32-entry speculative RAT with intra-group RAW/WAW bypass and multi-port undo restore.
- **I/O:** `rs1/rs2/rd/hasRd/newPrd(renameWidth)`, `writeEn(Bool)` → `prs1/prs2/stalePrd(renameWidth)`; `undo(renameWidth)`.
- **Cycle / Latency:** **0 cycles** lookup + intra-group bypass; **1 cycle** RAT update / undo.

### `CommitMap` (`src/main/scala/ooo/rename/CommitMap.scala`)
- **Role:** 32-entry architectural map updated strictly in-order on `Rob.commit`.
- **I/O:** `commit: Vec(commitWidth, Valid(CommitRecord))` → `archMap: Vec(32, UInt(prfIdxBits))`.
- **Cycle / Latency:** **1 cycle** (registered on commit).

### `RenameStage` (`src/main/scala/ooo/rename/RenameStage.scala`)
- **Role:** Combines `FreeList`, `RenameMap`, and `CommitMap`; stalls if `!freeList.allocOk`.
- **I/O:** `in(renameWidth)`, `stall`, `undo(renameWidth)`, `commit(commitWidth)` → `out(renameWidth)`, `ready(Bool)`.
- **Cycle / Latency:** **0 cycles** combinational rename path; **1 cycle** state updates.

---

## 5. Execute & Issue (`ooo.exec`)

### `PhysicalRegFile` (`src/main/scala/ooo/exec/PhysicalRegFile.scala`)
- **Role:** Parameterized `c.physRegs` × 32-bit register file (`p0` hardwired to 0) + `readyMask` scoreboard (`p0..p31` ready at reset).
- **Parameters:** `readPorts`, `writePorts`, `bypass: Boolean = true` (`false` in `Core` to prevent comb loop), `bypassWrites: Seq[Int]` (ports forwarded even when `bypass=false`; `Core` uses `Seq(2)`, the load port, for speculative wakeup, D-078).
- **I/O:** `read`, `write`, `allocClear`, `specSet(2)` (D-078: set at load issue), `forceClear` (miss/replay suspects) → `readyMask`. Order per cycle: `allocClear`/`forceClear`, then `specSet`, then writes (a write wins over a clear).
- **Cycle / Latency:** **0 cycles** read; **1 cycle** write + scoreboard update (`readyMask` visible next cycle).

### `IssueQueue` (`src/main/scala/ooo/exec/IssueQueue.scala`)
- **Role:** Parameterized `c.iqEntries` unordered issue queue; wakes up from `PRF.readyMask`, priority-selects up to `issuePorts` ready ops per cycle, squashes younger ops on `flushTag`. Entries with `isComplex` (RV32M) issue only on port 0 (`complexIssueWidth = 1`, D-060). Divide entries on port 0 wait for `divReady` (D-059). **Serialize** ops issue only when `robTag === robHeadTag` (D-075).
- **Parameters:** `issuePorts = 2`.
- **I/O:** `enq(renameWidth)`, `enqReady`, `readyMask`, `flushTag`, `divReady`, `robHeadTag`, `issueBlock` (register-driven: load-miss squash cycle or replay drain almost full, D-078) → `issue(issuePorts)`, `count`.
- **Cycle / Latency:** **1 cycle** enqueue-to-issue (registered entries); **0 cycles** select from stored entries; **1 cycle** flush take-effect.

### `MulUnit` (`src/main/scala/ooo/exec/MulUnit.scala`)
- **Role:** Fully pipelined RV32M multiplier (MUL/MULH/MULHSU/MULHU), `c.mulStages = 3` (D-013). Ops younger than `flushTag` are killed in every stage.
- **Parameters:** `c.mulStages` (must be 3; `require`).
- **I/O:** `in: Valid(MulReq(robTag, prd, hasRd, op = funct3[1:0], a, b))`, `flushTag: Valid(robTag)`, `killTag: Valid(robTag)` (exact-tag kill of a load-miss suspect, D-078) → `out: Valid(MulResp(robTag, prd, hasRd, data))`.
- **Cycle / Latency:** **3 cycles** issue-to-result (operands → 64-bit product → selected half); throughput 1/cycle. Writes PRF port 3 and ROB complete slot 3 (`Core`).
- **Notes:** Issue routing: RV32M only on issue port 0 (`isComplex`, D-060). `isDivOp` ops go to `Divider`, not here.

### `Divider` (`src/main/scala/ooo/exec/Divider.scala`)
- **Role:** Early-termination (aligned) divider for DIV/DIVU/REM/REMU (D-059). Restoring radix-2, one quotient bit per cycle; leading zeros skipped (`s = bitlen(|x|) - bitlen(|y|)`, `s+1` iterations). Divide-by-zero / signed overflow / `|x| < |y|` finish in the setup cycle. Abandons the request in progress on a flush that kills it (no response).
- **Parameters:** `CoreConfig` (tag/prd widths). Latency is data-dependent (not a parameter); `divEarlyOut` in `CoreConfig` is now unused by this unit (see D-059).
- **I/O:** `req: Flipped(Decoupled(DivReq(robTag, prd, hasRd, op = funct3[1:0], a, b)))`, `flushTag: Valid(robTag)`, `killTag: Valid(robTag)` (exact-tag kill, D-078) → `resp: Valid(DivResp(robTag, prd, hasRd, data))`.
- **Cycle / Latency:** fire in cycle 0; response in cycle **2** (special / `|x| < |y|`) or **3 + s** (`s` = bit-length difference, max **34** for `s = 31`). `req.ready` = idle state only (no flush term). Response goes to PRF write port 4 and ROB complete slot 4 (D-061, confirmed by D-062).
- **Scheduling:** `IssueQueue.divReady` blocks divide ops from issuing on port 0 while the divider is busy; dependents wake through the PRF write (no fixed latency assumed).

### `IntAlu` (`src/main/scala/ooo/exec/IntAlu.scala`)
- **Role:** Combinational RV32I ALU (ADD/SUB/SLT/SLTU/XOR/OR/AND/SLL/SRL/SRA, LUI, AUIPC) + branch comparator (BEQ/BNE/BLT/BGE/BLTU/BGEU) + JAL/JALR target + mispredict detection.
- **I/O:** `pc`, `inst`, `rs1Val`, `rs2Val`, `predTaken`, `predTarget` → `out: IntAluOut(rdVal, isCtrl, taken, target, mispredict)`.
- **Cycle / Latency:** **0 cycles** (combinational; 2 instances in `Core`).

---

## 6. Commit & Recovery (`ooo.commit`)

### `Rob` (`src/main/scala/ooo/commit/Rob.scala`)
- **Role:** Circular `c.robEntries` reorder buffer with wrap-bit age tags (D-021). Handles in-order allocation, out-of-order completion, in-order dual commit (exception-between-slots commits older only; `serialize` commits solo at head), and reverse ROB-walk undo on `flushTag`. Decode-time traps enqueue with `busy=false`. `trapDrop` removes the trapping head without commit and undoes its rename (D-075).
- **I/O:**
  - `enq(renameWidth)`, `enqReady`, `enqTags(renameWidth)`
  - `complete(nCmp)`: 0–1 ALU ports, 2 load, 3 mul, 4 div, 5–6 store apply (D-078)
  - `rebusy(renameWidth)`: load-miss suspects become busy again
  - `flushTag: Valid(robTag)` → `undoOut(renameWidth)`, `walkBusy`
  - `headTag` / `headValid` / `headPc` / `headBusy`
  - `commit(commitWidth)`, `trapValid/trapPc/trapCause/trapTag`, `trapDrop`, `count`
- **Cycle / Latency:** **1 cycle** enqueue, **1 cycle** complete, **1 cycle** commit; reverse walk takes `ceil(youngerCount / renameWidth)` cycles.
- **Second flush during a walk** (two mispredicts in consecutive cycles): the walk keeps its `walkPtr` and only retargets `walkStop` to the new flush's `nTail`; entries not yet undone are still undone. Restarting from `tailIdx` skipped them and corrupted the rename map and free list (found by `RiscvTestsCosimSpec` rv32ui/jalr).

### `RecoveryManager` (`src/main/scala/ooo/commit/RecoveryManager.scala`)
- **Role:** External/standalone recovery controller with penalty counter (`lastPenalty`, `penaltyValid`) for unit tests and future unified mispredict/trap recovery accounting.
- **Cycle / Latency:** **1 cycle** redirect + `ceil(youngerCount / renameWidth)` walk cycles.

---

## 7. CSR & HPM (`ooo.csr`)

### `CsrFile` (`src/main/scala/ooo/csr/CsrFile.scala`)
- **Role:** Adapted from Lab 3 `CsrFile` (Zicsr, `mstatus`/`mepc`/`mcause`/`mtvec`/`misa`, `mcycle`, `minstret` with `retireCount` for `commitWidth > 1`, `mhpmcounter3..10` / `mhpmevent3..10`). Trap cycles do not increment `minstret`.
- **I/O:** `csr.cmd`, `mret`, `trap(exception/interrupt/cause/epc/tval)`, `retired`, `retireCount(3)`, `events(8)`, `msip/mtip/meip`, `time` → `mcycle_value`, `minstret_value`, `trap.handler_pc`, `irq.valid`.
- **Cycle / Latency:** **0 cycles** CSR read; **1 cycle** CSR write / counter increment / trap state update.

### `HpmClassifier` (`src/main/scala/ooo/csr/HpmEvents.scala`)
- **Role:** Classifies every non-retire cycle into exactly one D12 partition event (1..8) for `mcycle` accounting identity.
- **Cycle / Latency:** **0 cycles** (combinational).

---

## 8. Memory / LSQ (`ooo.mem`)

### `IdealDMem` (`src/main/scala/ooo/mem/IdealDMem.scala`)
- **Role:** Ideal D-mem for M3/M4. `readLatencyCycles=0` (default): combinational read. `N>0`: single outstanding pipelined read (D-064 miss model).
- **I/O:** `read{addr,reqValid,data,respValid}`, `write{en,addr,data,size}`.
- **Cycle / Latency:** read **0** or **N**; write **1**.

### `Lsq` (`src/main/scala/ooo/mem/Lsq.scala`) — M5, ADR-0005
- **Role:** Parameterized Store Queue (`c.sqEntries`, circular, allocated at dispatch, drained in order after commit, 1/cycle) + Load Queue (`c.lqEntries`, allocated at dispatch, kept until commit). Stores go through a one-cycle stage: `storeExec` (issue) → stage → SQ update next cycle unless flushed or cancelled by `specKill`; that apply drives `storeDone` (ROB completion). Loads fill at issue (`loadExec`, by tag) and may start ahead of older stores with unknown addresses unless `mdpWait` (dependence predictor) is set; then they wait for all older store addresses. Data = memory word with **byte-wise oldest-to-newest SQ forwarding** (partial overlap, committed-not-drained stores included). `done` loads stay for ordering checks.
- **Ordering violation (D-015):** when a store applies, any younger LQ entry with data (`done` or responding this cycle) with overlapping bytes is a violation; the oldest is reported on `violation` (tag, pc, `ghSnap`, `rasSnap`).
- **Flush / replay:** `flushTag` invalidates younger LQ / uncommitted SQ entries; an in-flight read whose load was flushed is marked dead and its response dropped. LQ start is not gated by `flushTag` (keeps `loadResp` off the flush path for the PRF bypass). `holdStart` (register-driven) blocks new starts on the load-miss squash cycle; `replayReset` returns replayed loads to "not issued".
- **I/O:** `storeEnq`, `sqReady`, `loadEnq`, `lqReady`, `storeExec(2)`, `storeDone(2)`, `specKill`, `loadExec(2)`, `holdStart`, `replayReset(2)`, `loadResp`, `violation`, `commit`, `commitStore`, `flushTag`, `dmemRead`, `dmemWrite`.
- **Cycle / Latency:** load issue → start next cycle → resp after `memLatency` (0 = same cycle); store issue → SQ/ROB complete **1**; violation report **0** after apply (acted on by `Core` one cycle later); store commit-to-drain **1**; `commitStore` **0**.

### `ReplayQueue` (`src/main/scala/ooo/exec/ReplayQueue.scala`) — D-078 / ADR-0005
- **Role:** Keeps the previous cycle's issued `MicroOp`s. On a registered load miss, those younger than the load are `suspects`; they are copied into a drain FIFO (`replayEntries` capacity) and re-enqueued into the IQ at `renameWidth`/cycle. Flushes drop younger suspects and drain entries.
- **I/O:** `push(2)`, `flush`, `missValid`/`missTag`, `suspects(2)`, `deq(renameWidth)`, `deqReady`, `busy`, `almostFull`, `replayFireCount`.
- **Cycle / Latency:** window **1** cycle; suspects **0** (same cycle as miss); drain from the next cycle, `ceil(n / renameWidth)`.

### Speculative load wakeup and violation recovery (in `Core`)
- **Wakeup (D-078):** a tracked load (port 0 first, `!mdpWait`) sets its `prd` ready at issue (`specSet`); dependents issue next cycle and read the value through the PRF load-port bypass. No response at issue+1 → miss registered; at issue+2 the IQ and LQ start nothing, and the suspects get ROB `rebusy`, PRF `forceClear`, staged-store cancel, LQ `replayReset`, mul/div `killTag`, then IQ re-enqueue. A mispredicting suspect replays with its resolved direction/target as prediction. `replayCountLoadMiss` counts suspects.
- **Violation (D-015):** `Lsq.violation` is registered; next cycle (unless an older mispredict / trap / `mret` wins) flush with `flushTag = load.robTag - 1`, restore the load's `ghSnap`/`rasSnap`, re-fetch from its PC. `violationCount` counts recoveries.
- **Dependence predictor:** `mdpEntries` sticky bits indexed by `PC[log2(mdpEntries)+1:2]` (RSD `MemoryDependencyPredictor`), set when a violation is registered, read at dispatch into `MicroOp.mdpWait`.

---

## 9. Stubs & Planned Modules (Not Yet Implemented)

| Module | Target Milestone | Planned Role & Latency |
|---|---|---|
| **Non-blocking I$ / D$ + MSHRs** | M5 | RSD-matched cache geometry & fixed-latency memory model for M6 fair comparison. |
| **Devices (UART / CLINT / SimCtrl)** | M5 | Uncached, non-speculative, ROB-head only (Lab 3 seeds in `vendor/mycpu-lab3/`). |
| **Kanata Tracer** | M6 | Emit Kanata log viewable in Konata for both MyCPU and RSD. |
