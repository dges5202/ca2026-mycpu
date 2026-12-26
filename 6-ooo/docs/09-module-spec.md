# 09 — Module Specification & Timing Inventory (Living Document)

> **Maintenance rule (D-057):** Every time a new RTL module is added under `src/main/scala/ooo/`, or an existing module's architecture, I/O, or cycle latency changes, **update this file in the same commit**.

## 1. Top-Level Pipeline & Cycle Latency Summary (`Core`)

Current implemented path (`CoreConfig.RsdMatched`: 2-wide fetch/rename/issue/commit, ROB 64, IQ 16, PRF 64):

| Stage | Modules | Latency | Notes |
|---|---|---|---|
| **NP → IF** | `Fetch`, `IdealICache`, `BranchPredictor` | **1 cycle** | NP: next PC and I$ request (combinational ideal I$). IF: line buffer, prediction, history shift. A redirect is requested in its own cycle ([ADR-0008](decisions/ADR-0008-frontend-stages.md)) |
| **PD** | `Decode` | **1 cycle** | |
| **ID** | `DecodeRedirect`, RAS in `BranchPredictor` | **1 cycle** | jal / return / false-hit correction, registered, acts from RN |
| **RN** (Rename) | `RenameStage`, `Rob.enq`, `Lsq.storeEnq/loadEnq`, `PhysicalRegFile.allocClear`, dependence-predictor read | **1 cycle** | The only stage that stalls; NP to RN then hold (D-024) |
| **DS** (Dispatch) | `IssueQueue.enq` | **1 cycle** | Never stalls; RN counts this group as already in the IQ |
| **SC** (select) | `IssueQueue.issue`, `ReplayQueue.pop`, `PhysicalRegFile.wake` | **1 cycle** | 5 lanes: int 0, int 1, complex, load (also CSR / `mret` / `wfi` / fence), store ([ADR-0007](decisions/ADR-0007-issue-lanes.md)); the replay queue has priority |
| **IS → RR → EX** | stage registers in `Core`; `PhysicalRegFile.read` + bypass (int EX, int WB, mem MA, mem WB; D-020) in RR; `IntAlu` + AGU + CSR / `mret` in EX | **1 cycle each** | A uop with an invalid operand does nothing in EX and goes to the replay queue (D-087) |
| **After EX** | int: WB. mem: MT (`Lsq`), MA, WB. mul: EX2, EX3, WB. div: `Divider`, then WB | ALU **1**, mem **3**, mul **3**, div data-dependent | PRF write + ROB complete in WB; 5 PRF write ports (2 int, 1 load, 1 mul on port 3, 1 div on port 4, D-061). Cycle table: [ADR-0006](decisions/ADR-0006-backend-stages-valid-bit-replay.md) |
| **CM** (Commit) | `Rob.commit`, `FreeList.free`, `CommitMap`, `CsrFile` | **1 cycle** (in-order up to 2/cycle) | Exception between slots commits older only; serialize runs solo at head; CSR/`mret`/`wfi`/fence execute at issue-when-head (D-075) |
| **Recovery** | `Rob` reverse-walk (`undoOut`) + `Frontend.redirect` + GH/RAS restore | **1 + ceil(younger / renameWidth) cycles** | Mispredict reported in WB, flush + redirect 1 cycle later (5 cycles after select) with RAS/GH restore (D-073); trap → `handler_pc` + `trapDrop` + flush younger (D-075); IRQ: fetch stops, taken when IF to RN and the ROB are empty (ADR-0009); `bpUpd*` still tied off |

**Minimum fetch-to-commit latency (empty pipe, 1 ALU instruction):** NP → IF → PD → ID → RN → DS → SC → IS → RR → EX → WB → CM.
**Dependent select distance:** ALU 1 (back to back), load hit 3, mul 5 cycles (`WakeLatency`, the RSD values).

---

## 2. Config & Common (`ooo.config`, `ooo.common`)

### `CoreConfig` (`src/main/scala/ooo/config/CoreConfig.scala`)
- **Role:** Single source of truth for all microarchitectural parameters.
- **Named configs:**
  - `CoreConfig.RsdMatched`: `resetPc=0x1000`, `fetchWidth=2`, `renameWidth=2`, `commitWidth=2`, `robEntries=64`, `iqEntries=16`, `physRegs=64`, `archRegs=32`, `gshareEntries=2048`, `historyBits=10`, `btbEntries=1024`, `btbTagBits=4`, `btbTargetBits=13`, `rasEntries=4`, `rasRestore=true`, `icacheLineBytes=8` (2 words/line).
  - `CoreConfig.Tage`: `RsdMatched` with `predictor="tage"` (4096 bits, 44-bit history). `TageTag8`, `TageNoGate`: variants measured in M7.
  - `CoreConfig.named`: the configurations that can be built by name. `directionBits`: storage of the direction predictor. Specs run on another configuration with `SPEC_CONFIG=<name>` (`TestConfig`). The best M7 combination gets its own name when it is chosen.
- **Derived widths:** `robIdxBits`, `robTagBits = robIdxBits + 1` (wrap bit, D-021), `prfIdxBits`, `wordsPerLine`, `lineOffsetBits`.

### `Bundles` / `MemPort` / `MemMap` / `AgeTag` (`src/main/scala/ooo/common/`)
- `FetchedInst`: `pc(32)`, `inst(32)`, `fault(1)`.
- `MicroOp`: decoded + renamed fields (`valid`, `pc`, `inst`, `fault`, `lrs1/lrs2/lrd`, `hasRs1/hasRs2/hasRd`, `serialize`, `exception`/`cause`, `isBranch/isJal/isJalr/isCall/isReturn`, `isCsr`/`isMret`/`isWfi`/`isFence`, `jalTarget`, `predTaken/predTarget/predValid`, `ghSnap`, `rasSnap`, `robTag`, `prs1/prs2/prd/stalePrd`, `isComplex`, `isDivOp`).
- `Redirect`: `valid(1)`, `target(32)`.
- `UndoRecord`: `valid(1)`, `lrd(5)`, `stalePrd(prfIdxBits)`, `prd(prfIdxBits)`.
- `CommitRecord`: `valid(1)`, `pc(32)`, `inst(32)`, `robTag(robTagBits)`, `lrd(5)`, `prd(prfIdxBits)`, `freeStale(1)`, `stalePrd(prfIdxBits)`.
- `CommitTrace` / `TrapTrace` (in `Core.scala`): commit = `pc`/`inst`/`rd`/`rdVal` + optional `mem{addr,write,bytes,data}`; trap = Valid `pc`/`inst`/`nextPc`/`cause`/`tval`/`interrupt` (does not retire).
- Issue classes (RSD-matched, ADR-0007): 2 int, 1 complex (mul/div), 1 load (also serialize ops), 1 store; `MicroOp.onIntLane` / `isComplex` / `onLoadLane` / `isStore`, lane numbers in `CoreConfig`.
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
- **I/O:** Flipped `LineMemPort(c.icacheLineBytes, c.fetchMaxLines)`.
- **Cycle / Latency:** **0 cycles** (combinational response on `req.fire`). Returns `fault=true` if `lineAddr < base` or out of range.
- **Loader (D-095):** with `loadWords` > 0, a memory of that many words, empty after reset, instead of the ROM; `init` writes two words at once (`Core.io.memInit` with `dataSide` = 0), and the range ends after the last word written.

### `ICache` (`src/main/scala/ooo/frontend/ICache.scala`) — M5
- **Role:** RSD's I$ (`ICache.sv`): `icacheBytes` (4 KiB), `icacheWays` (2) ways, 8-byte lines (one memory entry), NRU replacement (RSD `UpdateNRUState` / `DecideWayToEvictByNRUState`), one miss at a time. Used by `Core` unless `idealCaches` (unit tests that count core cycles).
- **I/O:** Flipped `LineMemPort` to `Fetch`; `mem` (Decoupled `MemEntryReq`), `memSerial`, `memResp` to `MainMemory`; `missStart`.
- **Timing:** a request is looked up when made and answered in the same cycle, as `IdealICache`; `Fetch` registers the line (RSD reads the arrays in NP and compares in IF: same cycles). A request that misses is not taken, so `Fetch` asks again each cycle (RSD's stall). RSD's phases: READ_CACHE, MISS_READ_MEM_REQUEST (the cycle after the miss is seen in IF), MISS_READ_MEM_RECEIVE (until the entry with its serial), MISS_WRITE_CACHE; a hit only when RSD would be in READ_CACHE in the request's IF cycle. A miss waits 10 cycles (`ICacheSpec`); `icmiss` 11 per line on both cores.
- **Flush (`fence.i`):** RSD's FLUSH_PREPARE, FLUSH_PROCESSING (one set a cycle made invalid, with its NRU state: 256 cycles), FLUSH_COMPLETE (until `allDone`). A flush request is taken in READ_CACHE before a new miss; `reqAck` is low from a miss or a flush until it ends. No hit and no miss while flushing.
- **More lines (`fetchMaxLines` > 1, not RSD):** `more(k)` / `moreData(k)` bring the next lines if they hit as well; a missing one is not waited for and becomes the first line of the next request.
- **Way cases and early addresses (D-153; used only where `fetchWayCases`, D-154):** `opts(k)(w)` says, in the cycle after the request, whether line k comes from way w (line 0: the way that hit; line k > 0: as `more(k - 1)`), with that way's serial bits, so `Fetch` can work out its slots for each case before the tag compares end. `early` carries the three addresses that `req.bits.addr` chooses from (redirect target, next address, held PC) with the one that holds; the range check (`outside`, which feeds `req.ready`) is made for each and chosen after.
- **Difference:** RSD picks the victim from the NRU state of the set NP reads the cycle before the refill; ours from the missed set.

### `Fetch` (`src/main/scala/ooo/frontend/Fetch.scala`)
- **Role:** Line-based fetch unit (`depth=2` outstanding requests). Packs up to `fetchWidth` words from one cache line, or from up to `fetchMaxLines` consecutive ones (D-109; 1 in `RsdMatched`); kills younger slots after a predicted-taken branch; ends the group at a serialized op (SYSTEM / MISC-MEM opcode), which leaves alone (D-090); drops in-flight responses on redirect and requests the target in the same cycle.
- **I/O:**
  - `imem`: `LineMemPort(c.icacheLineBytes, c.fetchMaxLines, c.icacheWays)`; drives `early` (D-153)
  - `active`: `Input(Bool)`
  - `redirect`: `Input(Redirect)` (its low two bits are ignored, since fetched instructions are word-aligned, D-145)
  - `predTaken`: `Input(Vec(fetchWidth, Bool))`, `predTarget`: `Input(Vec(fetchWidth, UInt(32)))`
  - `deq`: `Decoupled(Vec(fetchWidth, Valid(FetchedInst)))`
  - `nextPc`: PC of the group that leaves the line buffer next; with nothing in flight, the next instruction (interrupt `mepc`, ADR-0009)
- **Cycle / Latency:** **1 cycle** (latches line into `bufValid/bufData/bufPc`; advances `pc` on `deq.fire` using combinational `deqNextPc`). For the next address, each slot's valid and serial bits are worked out for every case of the lines' ways (`imem.opts`, or none) and the I$ hits choose them (D-153; only where `fetchWayCases`, the 3-wide configurations, D-154); an assertion checks them against the bits of the chosen line.

### `Decode` (`src/main/scala/ooo/frontend/Decode.scala`)
- **Role:** Combinational RV32IM decoder + J-imm + call/return heuristics + system classify (D-075): `ecall`/`ebreak`/illegal word (golden model's rules) → `exception`+cause; `isCsr`/`isMret`/`isWfi`/`isFence` + `serialize`.
- **I/O:** `in: Input(Valid(FetchedInst))` → `out: Output(MicroOp)`.
- **Cycle / Latency:** **0 cycles** (combinational).

### `Gshare` / `Btb` / `Ras` / `BpTables` / `BranchPredictor` (`src/main/scala/ooo/frontend/`)
- **Role:**
  - `BpTables`: shared 2048-entry 2-bit PHT (`idx = Cat(pc(12,3) ^ gh, pc(2))`), 10-bit GH register, 1024-entry BTB (4-bit tag, target bits [14:2] as RSD) with `fetchWidth` combinational read ports (`ghPerSlot`: each slot with the history that includes the branches before it; `phtTrainCurrent`: training from the table's counter; both off in `RsdMatched`). Trained from the int lanes' WB (`upd`, one `BrResult` per lane) as RSD: the first result of a cycle writes, the last lane's waits in a 32-entry queue (one for the PHT, one for the BTB) that writes in a cycle with no direct write; a push to a full queue is dropped. Every branch and jump updates the PHT (fetch-time counter +-1); taken ones write the BTB.
  - `Tage` (`predictor = "tage"`, in place of the PHT): 512 x 2-bit base table, tagged tables of 128 / 64 / 64 entries with history 5 / 15 / 44; combinational read; `provider` (0 = base) travels in `phtPrev`. Trained by conditional branches only, one a cycle through the same kind of queue. Useful bits are cleared every 2^18 cycles.
  - `Ras`: 4-entry return address stack with full `RasSnapshot` save/restore (`c.rasRestore`, D-012/D-027).
  - `BranchPredictor`: wraps `BpTables` + `Ras`; shifts the GH once for each BTB-hit conditional slot, up to the first predicted taken (RSD `Gshare`).
- **I/O (`BranchPredictor`):**
  - Lookup: `lookupEn(fetchWidth)`, `lookupPc(fetchWidth)`, `lookupFire` (the group leaves IF: shift GH) → `predTaken`, `predTarget`, `predValid`, `ghSnap`, `rasSnap`, `rasPeek`.
  - Speculative RAS: `rasPush(Valid(UInt(32)))`, `rasPop(Bool)`.
  - Update / Restore: `upd(intIssueWidth)` (`Valid(BrResult(pc, target, taken, isCond, gh, phtPrev))`), `ghRestore`, `rasRestore`. A mispredicted conditional branch restores `(ghSnap << 1) | taken` (`Core`).
- **Cycle / Latency:** **0 cycles** lookup (combinational); **1 cycle** state update (registered PHT/BTB/GH/RAS).

### `DecodeRedirect` (`src/main/scala/ooo/frontend/DecodeRedirect.scala`)
- **Role:** Decode-time branch correction for `jal` target mismatch, predicted-taken branch whose BTB target is not its PC-relative target (item 0c), `return` (RAS peek) mismatch, and false BTB hit on non-control instructions (excludes `isReturn`). Kills younger slots in the same fetch group. An unpredicted `jalr` (`isJalr && !predTaken`) blocks younger slots: they neither redirect nor rename, because their path is wrong until EX resolves the `jalr` (D-066, provisional).
- **I/O:** `in: Vec(fetchWidth, MicroOp)`, `fire: Bool`, `rasPeek: UInt(32)` → `out: Vec(fetchWidth, MicroOp)` (the corrected slot carries the new prediction), `redirect: Redirect`, `kill`.
- **Cycle / Latency:** **0 cycles** (combinational).

### `Frontend` (`src/main/scala/ooo/frontend/Frontend.scala`)
- **Role:** The stages NP to RN: `Fetch` + `BranchPredictor` | `Decode` × `fetchWidth` | `DecodeRedirect` + RAS | `RenameStage`, with the registers between them, the common stall and the two flushes (`redirect`: all stages; decode correction: IF, PD, ID).
- **I/O:** `imem`, `active`, `redirect`, `stall`, `undo(renameWidth)`, `commit(commitWidth)`, BP update/restore ports → `out: Vec(renameWidth, MicroOp)`, `decodeRedirect`, `occupied` (IF to RN hold an instruction; used for interrupts), `occupiedR` (bit 0 from `Fetch.held`: buffer valid or request in flight, so `takeIrq` is a register without touching the predictor path, D-148, D-150), `nextPc`.
- **Cycle / Latency:** redirect to `out`: **4 cycles**; decode correction: **3 cycles** lost (ADR-0008).
- **Notes (D-073):** each renamed uop carries `rasSnap`, taken in ID before the group's own push or pop (`ghSnap` is taken in IF). Speculative RAS push/pop uses the **oldest surviving** call/return in the fetch group (slot 0 or slot 1), not only slot 0.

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
- **Role:** Parameterized `c.physRegs` × 32-bit register file (`p0` hardwired to 0) with two bits per register (`p0..p31` set at reset): `ready`, the scheduler's view, may be set early by `wake`; `valid` is set only by a write. A uop that reads `valid = false` is replayed (ADR-0006).
- **Parameters:** `readPorts`, `writePorts`, `bypass: Boolean = true` (`false` in `Core`, which has its own bypass in RR), `wakePorts` (5 in `Core`: 2 int, 1 load hit, 1 mul, 1 load response).
- **I/O:** `read` (data + `valid`), `write`, `allocClear`, `wake` → `readyMask`. Order per cycle: `allocClear`, then `wake`, then writes.
- **Cycle / Latency:** **0 cycles** read; **1 cycle** write + scoreboard update (`readyMask` visible next cycle).

### `IssueQueue` (`src/main/scala/ooo/exec/IssueQueue.scala`)
- **Role:** Parameterized `c.iqEntries` unordered issue queue; wakes up from `PRF.readyMask`, selects per class, lowest index first (complex, load, store: 1 each; int: RSD's interleaved picker, lane g sees entries g, g + `intIssueWidth`, …, D-023), squashes younger ops on `flushTag`. Divide entries wait for `divReady` (D-059). **Serialize** ops issue only when `robTag === robHeadTag` (D-075).
- **Parameters:** the `*IssueWidth` fields of `CoreConfig`.
- **I/O:** `enq(renameWidth)`, `enqReady`, `readyMask`, `flushTag`, `divReady`, `robHeadTag`, `issueBlock` (register-driven: the replay queue issues or is almost full, ADR-0006) → `issue(issueWidth)` (`valid` in SC, `bits` in IS from `RegNext(issueIdx)`, D-151), `wake(issueWidth)` (valid in SC from `entries`, D-142), indexed by lane, `count`.
- **Cycle / Latency:** **1 cycle** enqueue-to-issue (registered entries); **0 cycles** select (`issue.valid`, `wake`) from stored entries and **1 cycle** uop RAM read (`issue.bits` in IS, D-151); **1 cycle** flush take-effect.
- **Entries (D-088):** first-in, first-out free list, as RSD. Issued entries return one cycle after select; flushed ones two per cycle for 8 cycles while `renameHold` stops RN. `count` includes entries on their way back. A group that enters with a flush is dropped (every uop of it is younger, checked by an assert): the entries and the uop RAM are written from `enq` alone, and the flush only keeps the valid bits clear and the free list in place (D-148); `enqReady` does not look at the flush.

### `MulUnit` (`src/main/scala/ooo/exec/MulUnit.scala`)
- **Role:** Fully pipelined RV32M multiplier (MUL/MULH/MULHSU/MULHU), `c.mulStages = 3` (D-013). Ops younger than `flushTag` are killed in every stage.
- **Parameters:** `c.mulStages` (must be 3; `require`).
- **I/O:** `in: Valid(MulReq(robTag, prd, hasRd, op = funct3[1:0], a, b))`, `flushTag: Valid(robTag)` → `out: Valid(MulResp(robTag, prd, hasRd, data))`.
- **Cycle / Latency:** **3 cycles** from the EX cycle to the result (operands → 64-bit product → selected half); throughput 1/cycle. Writes PRF port 3 and ROB complete slot 3 (`Core`).
- **Notes:** Issue routing: RV32M only on the complex lane (`isComplex`). `isDivOp` ops go to `Divider`, not here.

### `Divider` (`src/main/scala/ooo/exec/Divider.scala`)
- **Role:** Early-termination (aligned) divider for DIV/DIVU/REM/REMU (D-059). Restoring radix-2, one quotient bit per cycle; leading zeros skipped (`s = bitlen(|x|) - bitlen(|y|)`, `s+1` iterations). Divide-by-zero / signed overflow / `|x| < |y|` finish in the setup cycle. Abandons the request in progress on a flush that kills it (no response).
- **Parameters:** `CoreConfig` (tag/prd widths). Latency is data-dependent (not a parameter). Used when `divEarlyOut = true` (default, D-083); `DivUnit()` picks the divider.
- **I/O:** `req: Flipped(Decoupled(DivReq(robTag, prd, hasRd, op = funct3[1:0], a, b)))`, `flushTag: Valid(robTag)` → `resp: Valid(DivResp(robTag, prd, hasRd, data))`.
- **Cycle / Latency:** fire in cycle 0; response in cycle **2** (special / `|x| < |y|`) or **3 + s** (`s` = bit-length difference, max **34** for `s = 31`). `req.ready` = idle state only (no flush term). Response goes to PRF write port 4 and ROB complete slot 4 (D-061, confirmed by D-062).
- **Scheduling (both dividers):** `IssueQueue.divReady` lets a divide issue only when the divider is idle and no other divide is in IS, RR, EX or the replay queue; dependents wake through the PRF write (no fixed latency assumed).

### `IterDivider` (`src/main/scala/ooo/exec/IterDivider.scala`)
- **Role:** T2's iterative divider (Lab 3 `mycpu.rv32im.Divider`, 34-cycle option) behind the handshake of `Divider`, for the comparison of D-081. Used when `divEarlyOut = false`.
- **I/O:** `DivIO`, the same as `Divider` (common base `DivUnit`).
- **Cycle / Latency:** fire in cycle 0; response in cycle **1** (divide by zero, signed overflow) or **34** (setup, 32 iterations, finish). Flush as `Divider`; `req.ready` = idle only.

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
  - `complete(nCmp)`: 0–1 ALU ports, 2 load lane (loads and serialize ops), 3 mul, 4 div, 5 store
  - `flushTag: Valid(robTag)` → `undoOut(renameWidth)`, `walkBusy`
  - `headTag` / `headValid` / `headPc` / `headBusy`
  - `commit(commitWidth)`, `trapValid/trapPc/trapCause/trapTag`, `trapDrop`, `count`
- **Cycle / Latency:** **1 cycle** enqueue, **1 cycle** complete, **1 cycle** commit; reverse walk takes `ceil(youngerCount / renameWidth)` cycles.
- **Second flush during a walk** (two mispredicts in consecutive cycles): the walk keeps its `walkPtr` and only retargets `walkStop` to the new flush's `nTail`; entries not yet undone are still undone. Restarting from `tailIdx` skipped them and corrupted the rename map and free list (found by `RiscvTestsCosimSpec` rv32ui/jalr).
- **Trap or refetch at the head** (`trapDrop`): the walk undoes everything down to and including the head, youngest first, so the head is last. `walkPtr` and `walkStop` are tags with the wrap bit, so this also works in a full ROB. The head used to be undone first; when a younger instruction wrote the same register, the rename map then pointed at a freed register and the core hung (found by ACT4 `InterruptsSm_wfi` and `Sm_misa`, 2026-12-20).

### `RecoveryManager` (`src/main/scala/ooo/commit/RecoveryManager.scala`)
- **Role:** External/standalone recovery controller with penalty counter (`lastPenalty`, `penaltyValid`) for unit tests and future unified mispredict/trap recovery accounting.
- **Cycle / Latency:** **1 cycle** redirect + `ceil(youngerCount / renameWidth)` walk cycles.

---

## 7. CSR & HPM (`ooo.csr`)

### `CsrFile` (`src/main/scala/ooo/csr/CsrFile.scala`)
- **Role:** Adapted from Lab 3 `CsrFile` (Zicsr, `mstatus`/`mepc`/`mcause`/`mtvec`/`misa`, `mcycle`, `minstret` with `retireCount` for `commitWidth > 1`, `mhpmcounter3..31` / `mhpmevent3..31` as 8-bit fields whose low bits select a `CoreEvents` ID (an ID at or above the event count selects none), D-116, D-133; `CoreConfig.hpmCounters = 0` removes them for synthesis). Trap cycles do not increment `minstret`; after a CSR write to `minstret[h]` the next retiring instruction (the writer) is not counted (RSD `minstretWritePending`).
- **I/O:** `csr.cmd`, `mret`, `trap(exception/interrupt/cause/irqCause/epc/tval)` (D-144), `retired`, `retireCount(3)`, `events` (`CoreEvents`, 0 to 7 each per cycle), `msip/mtip/meip`, `time` → `mcycle_value`, `minstret_value`, `trap.handler_pc`, `irq.valid`.
- **Cycle / Latency:** **0 cycles** CSR read; **1 cycle** CSR write / counter increment / trap state update.
- The instruction that writes `mcountinhibit` is itself counted by `minstret` according to the old value, as the golden model does.

### `CoreEvents`, `CyclePartition` (`src/main/scala/ooo/csr/CoreEvents.scala`)
- **Role:** the list of events by ID, and the partition: every cycle without a commit is in exactly one of 9 events, by the priority of D-111. Definitions: [`m7-counters.md`](../comparison/results/m7-counters.md).
- The signals are made at the end of `Core`; replay causes come from three masks over the physical registers that remember why a register last had no data.
- `CycleState` (`csr/CycleState.scala`) gives the raw conditions to the harness too (`+states=`), for the finer table of `scripts/cycle-partition.py`.
- **Cycle / Latency:** **0 cycles** (combinational).

### Pipeline log (`CoreConfig.pipeLog`)
- Off by default, and then no hardware. `PIPE_LOG=1 scripts/build-bench-sim.sh <dir>` prints what every stage holds to stderr; `scripts/kanata.py` turns it into a Kanata 0004 trace for Konata.

---

## 8. Memory / LSQ (`ooo.mem`)

### `IdealDMem` (`src/main/scala/ooo/mem/IdealDMem.scala`)
- **Role:** Ideal D-mem for M3/M4. `readLatencyCycles=0` (default): combinational read. `N>0`: single outstanding pipelined read (D-064 miss model).
- **I/O:** `read{addr,reqValid,data,respValid}`, `write{en,addr,data,size}`.
- **Cycle / Latency:** read **0** or **N**; write **1**.
- **Loader (D-095):** `init` writes two words at once (`Core.io.memInit` with `dataSide` = 1), for a test bench while the core is not active.

### `MainMemory` (`src/main/scala/ooo/mem/MainMemory.scala`) — M5
- **Role:** main memory with RSD's timing (`Memory.sv` + `MemoryLatencySimulator.sv`, fixed delay, D-042): one 64-bit entry per request.
- **Timing:** `req.ready` when not busy; busy 2 cycles after a read or a write. Taken in cycle t: the array is read or written in t + 1; read data in t + 7 with the request's serial (`nextSerial`, RSD `nextMemReadSerial`); `writeDone` in t + 4.
- **Loader:** `init` writes one entry at once, for a test bench while the core is not active (`Core.io.memInit`, D-094). `MemInit.dataSide` is for the ideal caches (D-095); one main memory takes both.
- **Size:** up to 64 KiB, registers with the image as reset value; larger (4 MiB for a whole program, `ElfRunSpec`) an array with no reset value, filled only through `init`.
- **Use:** in `Core` (unless `idealCaches`) one memory for instructions and data: the program image from `imemBase`, and `dmemInit` where the image has nothing; at least 8 KiB. Requests from the `ICache` first, then the `DCache` (RSD `MemoryAccessController`).

### `DCache` (`src/main/scala/ooo/mem/DCache.scala`) — M5
- **Role:** RSD's D$ (`DCache.sv`): `dcacheBytes` (4 KiB), 2 ways, 8-byte lines, write-back with dirty bits, tree-LRU (2 ways: evict the way not used last), `dcacheMshrs` (2) MSHRs with RSD's phases (victim read, write back if dirty, read the line, merge a store, write the cache, free).
- **Ports:** `load` (from `Lsq` in MT), `store` (the committed store at the SQ head), `mem` to `MainMemory`. The load, the store, then each MSHR take the two array ports in that order (RSD `DCacheArrayPortArbiter`).
- **Timing:** a lookup is answered in the cycle it is made, which `Lsq` makes in MT (RSD compares the tag in MT). A set with a valid MSHR never hits; a load to the MSHR's line takes the line from the MSHR once it has it. A miss gets a free MSHR (none in the set); the MSHR has the line 12 cycles after the miss (`DCacheSpec`), and a waiting load asks again 4 cycles later (D-093), `dcmiss` 21 as RSD. The MSHR is freed 2 cycles after its load got data (RSD RW), or when its load is flushed. A store hit writes at once; a store miss gets an MSHR that merges the bytes and writes the line dirty, then the store leaves the SQ.
- **Flush (`fence.i`, RSD `DCacheController`, `MSHR_PHASE_FLUSH_*`):** taken when every MSHR is free (`reqAck`); then loads and stores get no array port and MSHR 0 goes through every way of every set (512 lines): one array access reads the way and makes it invalid and clean, then, if it was valid and dirty, the line is written back (write, wait for its `writeDone`). About 3 cycles a line: 1545 cycles with one dirty line (`DCacheSpec`). Then `complete` until `allDone`.
- **Differences:** the replay queue is not modelled (D-093); an MSHR competes for the array ports with loads and stores of the same cycle (RSD: one cycle younger).

### `CacheFlushManager` (`src/main/scala/ooo/mem/CacheFlushManager.scala`) — M5
- **Role:** RSD's `CacheFlushManager`: flushes the I$ and the D$ for `fence.i`. Phases Free, SendRequest (until both caches give `reqAck`, then `req` to both), Processing (until both `complete`), Waiting (`complete` and `allDone` until `fence.i` asks again).
- **I/O:** `req` (a `fence.i` in EX), `complete`; `ic`, `dc` (`CacheFlushPort`: `req`, `reqAck`, `complete`, `allDone`). With the ideal caches (`idealCaches`, unit tests) both ports are tied to "done".

### `Lsq` (`src/main/scala/ooo/mem/Lsq.scala`) — M5, ADR-0005
- **Role:** Parameterized Store Queue (`c.sqEntries`, circular, allocated at dispatch, drained in order after commit, 1/cycle) + Load Queue (`c.lqEntries`, allocated at dispatch, kept until commit). Stores go through a one-cycle stage: `storeExec` (issue) → stage → SQ update next cycle unless flushed; that apply drives `storeDone` (ROB completion). Loads fill at issue (`loadExec`, by tag) and may start ahead of older stores with unknown addresses unless `mdpWait` (dependence predictor) is set; then they wait for all older store addresses. Data = memory word with **byte-wise oldest-to-newest SQ forwarding** (partial overlap, committed-not-drained stores included). `done` loads stay for ordering checks.
- **Ordering violation (D-015, D-150):** when a store applies, any younger LQ entry with data (`done` or responding this cycle) with overlapping bytes is a violation; with `violLate` (default) the oldest-load tournament tree is split across MA (4 group winners) and WB (final winner + `restart` RAM read), so `violation` and `violationInfo` arrive together in WB and `Core` acts in the cycle after WB.
- **Devices (D-091, D-092; `DevPort`):** UART, CLINT and SimCtrl addresses (`DevPort.isDevice`, from `MemMap`) go on `dev`, one request at a time. A committed store to a device drains to `dev` and waits until it is taken. A device load starts only if it was renamed serialized (`serial`), it is the ROB head (`robHeadTag`), and no older store is left in the SQ; its answer is held until the load can return it. `headGh` / `headRas` give the snapshots of the load at the ROB head, for the refetch.
- **Flush / replay:** `flushTag` invalidates younger LQ / uncommitted SQ entries; an in-flight read whose load was flushed is marked dead and its response dropped. LQ start is not gated by `flushTag`.
- **I/O:** `storeEnq`, `sqReady`, `loadEnq`, `lqReady`, `storeExec(storeIssueWidth)`, `storeDone(storeIssueWidth)`, `loadExec(loadIssueWidth)`, `respHold` (a CSR op is in MT: return no load this cycle), `loadResp`, `violation`, `commit`, `commitStore`, `flushTag`, `dmemRead`, `dmemWrite`.
- **Cycle / Latency:** load in EX → read in MT (next cycle) → resp after `memLatency` (0 = same cycle), then MA and WB in `Core`; store in EX → SQ update in MT, ROB complete in WB; violation report **0** after apply (acted on by `Core` one cycle later); store commit-to-drain **1**; `commitStore` **0**.

### `ReplayQueue` (`src/main/scala/ooo/exec/ReplayQueue.scala`) — D-087 / ADR-0006
- **Role:** Holds uops that reached EX with an invalid operand, one entry per cycle group (`replayEntries`), and issues them again straight into IS, in order, with the spacing they had (at most 5 cycles). The head waits while a source belongs to a load that has no data yet (`pendingMask`). Flushed uops are dropped in place.
- **Parameters:** `lanes` (a uop leaves on the lane it came from).
- **`fence.i`:** a `fence.i` at the head waits while `fenceIWait` (the caches are not flushed yet; RSD `cacheFlushComplete`).
- **I/O:** `push(lanes)`, `flush`, `pendingNext` (driven directly from `pendingLd`, without `allocClear`, D-150), `pendSet`, `pendClr`, `fenceIWait` → `pop(lanes)`, `popFire`, `almostFull` (4 free groups left, the number that can still be in IS, RR, EX and record), `hasDiv`, `count`.
- **Cycle / Latency:** recorded 1 cycle after EX; earliest pop in the next cycle.

### Wakeup, replay and violation recovery (in `Core`)
- **Wakeup (D-019):** from select, by latency (`WakeLatency`): int, load assumed to hit (`!mdpWait`), CSR (same latency as a load), mul. Divides, held loads and late loads wake when the result is known.
- **Replay (D-087):** `ready` is not taken back on a miss. Dependents read `valid = false` in RR, do nothing in EX and go to `ReplayQueue`; their own result stays invalid, which carries the miss further. The missed load stays in the LQ and completes by itself. `replayCountLoadMiss` counts recorded uops.
- **`flushHit`** (Core output, one bit per stage, `StageHit`): a flush dropped a uop in that stage this cycle; for test coverage. **`issued`**: lanes the IQ issues on this cycle.
- **Device-load refetch (D-092, RSD `MemoryTagAccessStage`):** a load in EX whose address is a device and that was not renamed serialized (`MicroOp.devSerial`) does not access the device; it takes the MT slot like a CSR op and completes in the ROB with `refetch`. At the head (`Rob.refetchValid`) the core flushes it as a trap (`trapDrop`, no CSR change), restores its `ghSnap`/`rasSnap` from the LSQ, and redirects to its pc with `serialNext`: fetch sends that instruction alone with `serial`, rename treats it as a serialized op (D-090), and it then reads the device.
- **Access faults (2026-12-20):** a load or store outside RAM and the device ranges raises cause 5 or 7 with mtval = the address; a misaligned access comes first (as T3). Checked in EX, so the access never reaches the LSQ, the D$ or a device. Only with `memImage` (a real memory map).
- **Instructions that fault still write their register** (a load with a fault or waiting for its refetch, a misaligned jump), with a value nobody can commit. Otherwise the instructions that read it are never valid, go round in the replay queue, and its priority keeps older instructions in the IQ: the core hung (found by `scripts/golden-random.py`, 2026-12-20).
- **Violation (D-015):** `Lsq.violation` is registered; next cycle (unless an older mispredict / trap / `mret` wins) flush with `flushTag = load.robTag - 1`, restore the load's `ghSnap`/`rasSnap`, re-fetch from its PC. `violationCount` counts recoveries.
- **`fence.i` (RSD `MemoryExecutionStage`, `ReplayQueue`, `EXEC_STATE_REFETCH_NEXT`):** decoded and renamed as a serialized op (D-090), so it runs alone at the ROB head with the SQ empty. In EX it asks `CacheFlushManager`; until the flush is done it goes to the replay queue, which issues it again then. Then it goes on to MT like a CSR op and completes in WB, and in the cycle after WB (as a violation) everything younger is flushed and fetch starts again at its pc + 4, with its `ghSnap` / `rasSnap`. The co-sim test `verif/riscv-tests/own/fence_i.S` stores a new instruction over code that is in the I$, runs `fence.i` and calls it.
- **Dependence predictor:** `mdpEntries` sticky bits indexed by `PC[log2(mdpEntries)+1:2]` (RSD `MemoryDependencyPredictor`), set when a violation is registered, read in RN into `MicroOp.mdpWait`.

---

### Devices (`ooo.dev`, `ooo.soc`) — M5, D-091
- **`Clint`, `Uart` (with `UartTx`, `UartRx`), `SimCtrl`:** T5's devices on `ooo.common.MemPort`, unchanged except the package; each answers a request in the cycle it takes it, and acts only on full-word writes (D12). `SimCtrl.retired` is the number of instructions retired in the cycle.
- **`DevBus`:** `Core.io.dev` to the three devices by address (`MemMap`): word address, byte strobes and data shifted into the word for a store; a read answers one cycle after it is taken, shifted so the bytes from `addr` come first.
- **`CoreSystem`:** `Core` + `DevBus` + devices. CLINT → `msip`, `mtip`, `time`; SimCtrl `MEIP` or UART `irq` → `meip`; `Core.io.retireCount` → SimCtrl. I/O: `active`, `commitTrace`, `exit`, `putc`, `mark`, `txd`, `rxd`, `memInit` (with `memImage`: an empty main memory the test bench fills, as `ElfRunSpec` does with an ELF's segments). Not yet the spec's Verilator harness (`6-ooo/sim/`, `docs/ooo-harness.md`, M6).

## 9. Stubs & Planned Modules (Not Yet Implemented)

| Module | Target Milestone | Planned Role & Latency |
|---|---|---|
| **Devices (UART / CLINT / SimCtrl)** | M5 | Uncached, non-speculative, ROB-head only (Lab 3 seeds in `vendor/mycpu-lab3/`). |
| **Kanata Tracer** | M6 | Emit Kanata log viewable in Konata for both MyCPU and RSD. |
