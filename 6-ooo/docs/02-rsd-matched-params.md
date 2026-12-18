# RSD-matched parameter table

Source: RSD v1.2.0 `Processor/Config/MicroArch.toml` (+ cited SV), after CA2026 freeze
(`0001-ca2026-freeze.patch`, [D-042](../decision.md)).  
MyCPU column = `CoreConfig.RsdMatched` in `src/main/scala/ooo/config/CoreConfig.scala` (M1).

| Parameter | RSD v1.2.0 (freeze) | MyCPU `RsdMatched` | Match? | Notes |
|-----------|---------------------|--------------------|--------|-------|
| Fetch / decode / rename / dispatch width | 2 | 2 | yes | |
| Commit width | 2 | 2 | yes | |
| Fetch crosses I$ line? | No | No | yes | `fetchCrossLine=false` |
| I$ line size | 8 B | 8 B | yes | |
| I$ size / assoc | 4 KiB / 2-way | 4 KiB / 2-way | yes | index_base=9, line=8 → 512 lines × 2 ways |
| D$ size / assoc | 4 KiB / 2-way | 4 KiB / 2-way | yes | WB |
| D$ MSHRs | 2 | 2 | yes | |
| Memory entry width | 64 bit | 64 bit | yes | |
| Mem extra delay | **fixed** (`FLUCTUATION_RANGE=1` → 0 extra) | fixed 0 extra | yes | D-042; base process latency still RSD’s 2 |
| Active list (ROB) | 64 | 64 | yes | |
| Issue queue | 16 | 16 | yes | unified IQ |
| Load queue | 16 | 16 | yes | |
| Store queue | 16 | 16 | yes | |
| Physical regs | 64 | 64 | yes | unified PRF (D-007); Reg(Vec) first (D-026) |
| Replay queue | 20 | 20 | yes | valid bit, only uops with invalid data replay ([D-087](../decision.md)); our missed load waits in the LQ instead of being replayed itself (ADR-0006) |
| IQ wakeup | dependency matrix | **CAM tag** | **no** | D-009 intentional |
| IQ select policy | interleaved picker | the same | yes | D-023, slice 00e ([ADR-0007](decisions/ADR-0007-issue-lanes.md)) |
| IQ entry allocation | free list, in release order; flushed entries return 2 per cycle, rename waits | the same | yes | D-088 ([ADR-0007](decisions/ADR-0007-issue-lanes.md)) |
| Flush / age | head–tail range | wrap-bit age tag | equiv | D-021 / D-022 |
| Int issue pipes | 2 | 2 | yes | own lanes since slice 00c ([ADR-0007](decisions/ADR-0007-issue-lanes.md)) |
| Complex (mul/div) | 1 | 1 | yes | mul 3-stage (D-013); div: port of RSD `QuickDivider` since D-096 (D-059 early termination commented out) |
| Load / store pipes | 1 / 1 | 1 / 1 | yes | CSR, `mret`, `wfi`, fence use the load lane, as in RSD |
| Pipeline stages | NP IF PD ID RN DS SC, then IS, RR, EX, WB (mem adds MT, MA) | the same | yes | D-016; [ADR-0006](decisions/ADR-0006-backend-stages-valid-bit-replay.md), [ADR-0008](decisions/ADR-0008-frontend-stages.md). Measured on both cores: see the latency probe below |
| Serialized ops (CSR, fence, ecall, ebreak, mret, wfi) | alone in rename; rename waits for an empty ROB, then until the op has retired (fence: and an empty SQ) | the same; the op is split off at fetch instead of decode | yes | D-090 ([ADR-0008](decisions/ADR-0008-frontend-stages.md)) |
| `fence.i` | `CacheFlushManager`: D$ written back line by line by MSHR 0, I$ made invalid set by set; `fence.i` waits in the replay queue, then everything younger is flushed and fetch starts at pc + 4 | the same (`fence_i` co-sim test: 3609 cycles, RSD 3717 with its reset stub) | yes | — |
| FP / Zba / Zicond / Zicfilp | off | off | yes | freeze |
| gshare PHT | 2048 × 2-bit | 2048 × 2-bit | yes | hist 10 (D-027) |
| BTB | 1024, partial tag, target bits [14:2] | the same | yes | target bits since item 0c; decode checks a predicted-taken branch's target, as RSD |
| taken on a BTB hit | only if the PHT counter says taken, `jal` / `jalr` / `ret` included (`Gshare.sv`) | the same | yes | D-098 |
| history after an EX mispredict | restored at the branch's WB, fetch redirected a cycle later, so that cycle's IF group shifts it again | the same (`ghShiftOnRestore`) | yes | D-098 |
| history in the slot after a predicted-taken jump | shifted by a BTB-hit conditional branch there (only a taken conditional branch stops the lanes) | the same (`ghShiftAfterJump`) | yes | D-098 |
| BP training | at WB, wrong path included, 32-entry queues | the same (queue full: ours drops) | yes | item 0a, 2026-12-15 |
| RAS depth | 4 | 4 | yes | |
| RAS recovery | RSD: none | **full snapshot** | **no** | D-012 / D-027 intentional |
| Mem dep table | 1024 by load PC | 1024 | yes | |
| Device access | stores after commit; a device load that is not serialized is fetched again from the ROB head and renamed serialized (`EXEC_STATE_REFETCH_THIS_SERIALIZED`) | the same | yes | D-092; device port D-091; waiting in the LQ instead is idea I-16 |
| Ordering violation recovery | the store is marked `EXEC_STATE_REFETCH_NEXT` (`MemoryTagAccessStage.sv`); when it commits, everything after it is flushed and fetched again | **the next cycle, flush from the violating load and fetch it again**; instructions between store and load stay | **no** | D-015 intentional ([ADR-0005](decisions/ADR-0005-true-spec-wakeup-and-ordering.md)); partial replay is idea I-15 |
| Bypass | int EX, int WB, mem MA, mem WB | the same four | yes | none from complex; full bypass optional (D-020) |
| Wakeup timing | int 1, mem 3, complex 5 | int 1, mem 3, complex 5 | yes | D-019; divider wakes on done. |

## Cannot match / intentional differs

| Item | Why |
|------|-----|
| IQ wakeup | CAM vs RSD `ProducerMatrix` ([D-009](../decision.md)) |
| RAS recovery | Whole-RAS snapshot ([D-012](../decision.md)); RSD does not restore |
| Ordering violation recovery | From the violating load, at once ([D-015](../decision.md)); RSD flushes after the store when the store commits |
| Post-matched BP | Fetch-time RAS etc. only in non-`RsdMatched` configs after M6 measure ([D-028](../decision.md), leaderboard) |

## Latency probe (2026-12-15, after D-088; cache rows 2026-12-16)

The same program (`verif/probe/latency.S`) on RSD's Verilator model and on MyCPU, commit cycles. The rows above `icmiss` are cache hits. Adding the cache kernels moved the code, and RSD then gave `loadalu` 5, `misp` 22, `par` 28 (MyCPU 4, 18, 16); the table keeps the 2026-12-15 layout for those.
Run it with `sbt "testOnly *LatencyProbeSpec"`. Both cores must commit the same PCs as Spike.

| Probe | What | RSD | MyCPU | Why different |
|---|---|---|---|---|
| `alu` | ALU to ALU | 1 | 1 | |
| `load` | load to load address | 3 | 3 | |
| `loadalu` | load, ALU, next load | 4 | 4 | |
| `mul` | mul to mul | 5 | 5 | |
| `jal` | jal without BTB entry to its target | 4 | 4 | |
| `mispfull` | operand of a mispredicted branch to its target, window full of wrong path | 42 | 40 | both wait for the ROB walk |
| `viol` | operand of a store to the violating load, window full | 45 | 43 | both wait for the ROB walk |
| `misp` | as `mispfull`, empty pipeline | 23 | 18 | RSD's target waited 5 cycles in the IQ (entry order). Rename goes on 10 cycles after the recovery on both (D-088; 16 in total before) |
| `div1` | divide to divide, 1-bit quotient, dividend 1 | 8 | 8 | same since D-096 (7 before) |
| `div16` | divide to divide, 16-bit quotient, 31-bit dividend | 38 | 38 | same since D-096 (22 before) |
| `csr` | ALU, CSR read, ALU | 21 | 18 | serialized as RSD since D-090 (9 before); the rest is not traced yet |
| `par` | 32 ALU ops that wait for one result | 27 | 15 | not a fixed latency: depends on which entries are free. RSD gave 17 in another layout of the probe; ours took 35 before D-088 |
| `icmiss` | straight-line code, I$ miss on every 8-byte line (per line) | 11 | 11 | same since the I$ (M5): RSD's `ICache.sv` on RSD's memory timing. `ICacheSpec`: a fetch that misses waits 10 cycles |
| `dcmiss` | load to load address, D$ miss on every load | 21 | 21 | same since the D$ (M5) and D-093: the MSHR has the line 12 cycles after the miss (`DCacheSpec`: victim read 3, memory 1 + 7, then `MISS_WRITE_CACHE_REQUEST`); RSD's load then comes back from the replay queue through IS, RR, EX; ours waits in the LQ and asks again 4 cycles after the MSHR has the line (D-093). Not modelled: RSD's in-order replay queue, where a waiting load holds up the ones behind it |

## Measurement alignment checklist

- [x] Same GCC + flags + opt level — Ubuntu 13.2 + picolibc ([D-005](../decision.md))
- [ ] Timed code address ≡ way size (2 KiB) modulo — enforce at M6 harness
- [ ] Kanata commit PC regions match — M3+
- [x] `mcycle`/`minstret` timed-region protocol — RSD ports via [D-043](../decision.md) (32-bit); MyCPU 64-bit high/low/high
- [x] Fixed memory delay both sides — D-042; RSD memory: a request is taken when not busy, busy 2 cycles after it, read data 7 cycles after it is taken (`ooo.mem.MainMemory`, from `Memory.sv` and `MemoryLatencySimulator.sv`). Miss cost measured: `icmiss`, `dcmiss` above

## Post-matched improvement order (from fixed-latency BP probes)

See [`comparison/results/rsd-bp-experiments-leaderboard.md`](../comparison/results/rsd-bp-experiments-leaderboard.md) and [`08-branch-prediction.md`](08-branch-prediction.md).  
Short version: **fetch-RAS + RAS restore** for balanced/call-ret; **TAGE v2** (D-048) for CoreMark-class history; skip tag8 / alloc-NT / TAGE **v1**.
