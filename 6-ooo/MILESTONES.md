# Milestones

Exit a milestone only when its **exit criteria** are checked.  
Do not start sweeps (M7) before RSD-matched comparison (M6).

**Two phases ([D-084](decision.md)):**

| Phase | Milestones | Aim |
|-------|------------|-----|
| 1. Match RSD | M0-M6 | `RsdMatched` copies RSD's structure and is measured fairly against it |
| 2. Beat RSD | M7 | Ablation: swap one module or size at a time, then combine; ideas in [`docs/10-ideas.md`](docs/10-ideas.md) |
| Finish | M8-M10 | Verification, synthesis cost, report |

No improvement from phase 2 goes into `RsdMatched`.

Legend: **P0** must ship · **P1** strongly expected · **P2** optional extension in spec

**Lab 3 seeds:** finished T1–T3 copies live in [`vendor/mycpu-lab3/`](vendor/mycpu-lab3/).  
Which file feeds which milestone: [`docs/07-lab3-reuse-by-milestone.md`](docs/07-lab3-reuse-by-milestone.md).  
Seeds ≠ exit criteria; sbt wiring still waits on [D-018](decision.md) / ADR-0001.

---

## M0 — Scaffolding & baseline inventory · P0

**Goal:** Worktree, agent rules, and know what we reuse from Lab MyCPU / RSD.

**Exit criteria**

- [x] This repo documented (`README`, `AGENTS`, `PROGRESS`, docs stubs)
- [x] Note Lab MyCPU task status (T1–T3 done; T4/T5 todo) — [`notes/learning/baseline-mycpu.md`](notes/learning/baseline-mycpu.md)
- [x] Toolchain / test-environment plan: [`docs/05-toolchain.md`](docs/05-toolchain.md)
- [x] RSD v1.2.0 cloned; smoke + patch in `third_party/README.md` / `comparison/rsd-patches/`
- [x] Microarch A–I decisions in `decision.md` (D-007..D-016) + architecture draft §6
- [x] ADR-0001: RTL/sbt layout — Accepted ([D-025](decision.md)); M1 started after T4 ([D-049](decision.md))

**Deliverables:** docs + third_party smoke notes (no OoO RTL required until M1)

---

## M1 — Parameterized skeleton · P0

**Goal:** `CoreConfig` / RSD-matched named config; module hierarchy stubs; harness hooks.

**Exit criteria**

- [x] All structure sizes are Scala parameters (widths, ROB/IQ/LQ/SQ, PRF, caches, predictors)
- [x] Named config `RsdMatched` exists and lists known unmatched params
- [x] Empty or stub modules compile under Chisel 7.16.0
- [x] Single smoke elaboration test

**Lab3 seeds:** `vendor/.../sim/lint.vlt`, `docs/hpm-events.md` (doc only)

**Deliverables:** root sbt (ADR-0001) + `docs/02-rsd-matched-params.md` filled

---

## M2 — Front end + branch prediction · P0

**Goal:** Fetch / decode / rename / dispatch at configured width; gshare+BTB+RAS; TAGE selectable later.

**Exit criteria**

- [x] Parameterized fetch (including “no cross line” mode for RSD-matched) — line fetch + width-2 pack
- [x] Rename map + free list; ROB-walk recovery **stated** in [ADR-0002](docs/decisions/ADR-0002-rename-recovery.md) (walk RTL in `Rob`)
- [x] gshare with documented indexing vs RSD; BTB; RAS (dual-slot lookup via `BpTables`)
- [x] Mispredict recovers speculative state; penalty measurement hook defined (`RecoveryManager`)
- [x] Directed tests: nested mispredict + wrong-path call/return e2e (`CoreExecSpec`; `RobSpec` mid-walk flush)

**Lab3 seeds:** none as drop-in (new FE). T4 Fetch ideas adapted in `ooo.frontend.Fetch`.

---

## M3 — ROB, commit, precise traps, CSRs · P0

**Goal:** In-order commit; T3-compatible trap/CSR/`minstret` behavior; serialization at ROB head.

**Exit criteria**

- [x] Commit width parameterized; exception between slots commits older only (`Rob` + RobSpec)
- [x] `ecall`/`ebreak`/faults do not retire; `minstret` via adapted `CsrFile` (+ `retireCount` for width>1)
- [x] Serialize only at ROB head (alone); CsrFile present — CSR/`mret`/`wfi`/fence issue-at-head (D-075)
- [x] Co-sim commit records (PC, insn, rf write, store, trap) for width≥1 — `CommitTrace` + `trapTrace` (CoreExecSpec)

**Lab3 seeds:** `CsrFile.scala`, `HpmEvents.scala`; harness `Iss.scala`, `CoSim2.scala`, `RetireLog.scala`

---

## M4 — Issue, execute, mul/div, wakeup/replay · P0

**Goal:** IQ wakeup/select; integer + complex + load/store issue classes; speculative load wakeup + replay scheme.

**Exit criteria**

- [x] Issue classes documented (RSD-matched: 2 int, 1 complex, 1 load, 1 store; no FP) — `docs/09-module-spec.md` / ADR-0004
- [x] Speculative wakeup of load dependents; **replay scheme stated** (now ADR-0006 / D-087, valid-bit replay; before: ADR-0004 / D-011, ADR-0005 / D-078); `replayCountLoadMiss`
- [x] Pipelined mul + iterative div (T2-style) with handshake
- [x] ChiselSim: load miss + dependent chain + replay (`CoreExecSpec`, IdealDMem latency)

**Lab3 seeds:** `Multiplier.scala` ([D-013](decision.md) 3-stage), `Divider.scala` ([D-017](decision.md) at M4)

---

## M5 — LSQ, caches, devices, fence.i · P0

**Goal:** Non-blocking caches; LSQ forwarding & ordering; MMIO at ROB head only; `fence.i`.

**Exit criteria**

- [x] LQ/SQ sizes parameterized; byte-wise STL forwarding + partial overlap (`LsqSpec`)
- [x] Younger loads vs unknown older stores; violation detect + recover from the load (D-015, ADR-0005; `LsqSpec`, `CoreExecSpec`)
- [x] Dependence predictor table (RSD-like) parameterized (`mdpEntries`, ADR-0005; `CoreExecSpec`)
- [x] I$ / D$ params; RSD-matched policies; MSHRs (I$ NRU, D$ tree-LRU write-back, 2 MSHRs; miss latency `icmiss` / `dcmiss` same as RSD, docs/02)
- [x] UART/CLINT/SimCtrl uncached, non-speculative, ROB-head only (D-091 device port, D-092 refetch as RSD; `CoreExecSpec`, `CoreSystemSpec`)
- [x] `fence.i` + `jit` / ACT4 Zifencei path identified (`ElfRunSpec`: Lab MyCPU's `jit.elf` and ACT4 `Zifencei-fence.i-00.elf` run on `CoreSystem`)
- [x] Tests: forwarding, ordering violation, store miss, non-spec device, fence.i (`LsqSpec`, `CoreExecSpec`, `DCacheSpec`, `CoreSystemSpec`, co-sim `own/fence_i`)

**Lab3 seeds:** `Uart.scala`, `Clint.scala`, `ClintModel.scala`, `SimCtrl.scala` (caches/LSQ are new)

---

## M6 — RSD-matched bring-up & fair comparison harness · P0

**Goal:** Same software, flags, memory timing; IPC via `mcycle`/`minstret`; Kanata both sides.

**Exit criteria**

- [x] RSD built with FP/Zba/Zicond/Zicfilp disabled as spec ([D-042](decision.md) freeze)
- [x] Fixed memory delay (RSD fluctuation range 1); MyCPU same; miss latency stated (`icmiss`/`dcmiss` in `docs/02`)
- [x] Timed regions: committed PC streams match: CoreMark, Dhrystone and the 13 Embench benches, every commit (`comparison/results/pc-stream.csv`; from the commit stages, not Kanata files)
- [x] CoreMark (IPC only), Dhrystone, Embench subset running on both (Dhrystone + CoreMark ✓; Embench 15/15 on MyCPU, 13/15 on RSD — picojpeg, wikisort do not fit RSD's ROM)
- [x] Pipeline split, issue ports and select policy as in RSD (D-079); no "not yet" left in `docs/02-rsd-matched-params.md` (intentional differs only)
- [x] Branch predictor training on and the remaining RSD mismatches fixed (PROGRESS items 0a / 0c, 2026-12-15..16; D-073 training deferral lifted for RSD-matched)
- [x] `RsdMatched` vs RSD ≤5%, larger gaps explained, not tuned away (D-085, D-104): Dhrystone **+3.3%** OK; CoreMark **+4.0%** OK (D-098) (cause: RSD global-history timing, `coremark-gap.md`); Embench geo-mean **+4.8%** over 13 at RSD's code addresses (D-100, D-102; D-099: picojpeg, wikisort exceptions); 7 of 13 within 5%; still over: slre +24%, ud +12%, sglib +9%, qrduino +7%, nettle-aes +7%, crc32 -5.3%; causes in `embench-gap.md` (not traced: the source of RSD's extra history noise, and which part of RSD makes overlapping misses dearer)
- [x] Tables checked into `comparison/` — `ipc.csv`, `pc-stream.csv`, `coremark-gap.md`, `embench-gap.md`; method in `docs/ooo-harness.md`

**Lab3 seeds:** `hpm-events.md` / `HpmEvents` (extend); co-sim helpers from M3

**Success gate for later claims:** harness trusted, not “we beat RSD yet”

---

## M7 — Beat RSD + attribution · P0

**Goal:** one best config, chosen by CoreMark IPC alone and committed before the other suites run, beats RSD default on each of CoreMark, Dhrystone and Embench (geo-mean); attribution from RSD-matched.

**Exit criteria**

- [x] Each experiment = `RsdMatched` + one named change, then the combination and the interaction
- [x] Sweeps: TAGE @ same storage; fetch across lines; width; window; combination
- [x] Per-workload IPC + geo-mean per suite ([`m7-best.md`](comparison/results/m7-best.md))
- [ ] Explanations for RSD-matched wins/losses
- [x] Partition accounting identity holds; event counters reported ([`m7-counters.md`](comparison/results/m7-counters.md))
- [x] Kanata samples for key workloads (`comparison/kanata/`: CoreMark on RSD, `RsdMatched` and the chosen configuration; all three open in Konata v1.2.0)

---

## M8 — Verification freeze · P0

**Goal:** Every sweep config passes the full verification list.

**Exit criteria**

- [ ] `rv32ui` / `rv32um` + ACT4 (`mycpu-t3` expected count)
- [ ] Co-sim up to commit width
- [ ] All listed OoO ChiselSim cases
- [ ] Workloads + `jit` match rv32emu
- [ ] `verilator --lint-only -Wall` clean under agreed waivers

---

## M9 — Vivado cost · P0

**Goal:** Zynq-7020 post-impl for RSD default, MyCPU RSD-matched, best MyCPU.

**Exit criteria**

- [x] LUT / FF / BRAM / timing reported; caches in BRAM; HPM off for both ([`m9-vivado.md`](comparison/results/m9-vivado.md), 2026-12-21)
- [x] Estimated throughput = IPC × frequency discussed honestly (best configuration 42.4 against RSD 59.0; to be discussed in the report)

---

## M10 — Deliverables package · P0

**Goal:** Public English artifacts + demo materials required by course.

**Exit criteria**

- [ ] HackMD development log complete
- [ ] Full reproducible source
- [ ] Illustrated video **≥ 25 minutes** ([arch2026-projects](https://hackmd.io/@sysprog/arch2026-projects): own voice, no TTS; members + contributions clear)
- [ ] Recording of the full defense with an AI agent, **≥ 20 minutes** (same page)
- [ ] Short reflection on the development process, AI-use log and disclosure of what the student decided ([AI guidelines](https://hackmd.io/@sysprog/arch2026-ai-guidelines) 4.1, 4.2)
- [ ] Demonstrate / materials before **Jan 19, 2027**
- [ ] AI usage disclosed per course guidelines

---

## Optional (spec) · P2

- Widen RSD toward best MyCPU config (only if RSD tests pass)
- TAGE vs gshare at 4 / 16 / 64 Kbit
- Store sets instead of RSD-style dependence table
- Synth more MyCPU width points
