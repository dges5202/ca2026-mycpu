# Out-of-Order Superscalar MyCPU That Surpasses RSD in IPC — development log

- Student: 吳東岳 (`dges5202`), individual project
- Course listing: https://hackmd.io/@sysprog/arch2026-projects
- Detailed spec: https://hackmd.io/@sysprog/HJUp6qVx7l
- Source code: https://github.com/dges5202/ca2026-mycpu/tree/ooo/6-ooo (the student's MyCPU fork, branch `ooo`, directory `6-ooo/`, D-126); pushed on 2026-12-22
- Deadline: materials and demonstration before 2027-01-19
- This page is a running log: new entries are added at the end of [Development log](#Development-log), earlier text is only corrected, not replaced.

## 1. Goal

Rebuild MyCPU (Lab 3, five-stage, in-order, single issue, RV32IM + Zicsr/Zicntr/Zihpm/Zifencei) as a **parameterized out-of-order superscalar core in Chisel 7**, and beat **RSD v1.2.0** in IPC on the same workloads, under the same ISA, compiler, cache configuration and memory timing.

Rules of the spec that shape the work:

- Two phases ([D-084](#Decisions)): first `RsdMatched`, a configuration that copies RSD's structure and is measured within 5 % of RSD ([D-085](#Decisions)); then one change at a time (TAGE, fetch across lines, width, window) and their combination, so that width gains are separated from other gains.
- One best configuration, chosen by **CoreMark IPC alone** and committed before the other suites run, must beat RSD on CoreMark, Dhrystone and Embench-IoT (geometric mean).
- Same binaries, flags and code addresses on both cores; IPC from `minstret` / `mcycle` (double-read); fixed memory delay on both sides.
- Area and timing from Vivado 2024.2 (xc7z020) for three designs: RSD, `RsdMatched`, the best configuration.

## 2. Status (2026-12-21)

| Milestone | State |
|---|---|
| M0 to M5: skeleton, front end, ROB / CSR / traps, issue / execute / replay, LSQ / caches / devices / `fence.i` | done |
| M6: `RsdMatched` against RSD, fair harness | done: Dhrystone +3.3 %, CoreMark +4.0 %, Embench geo-mean +4.7 % (13 programs) |
| M7: beat RSD, attribution | measured; best configuration chosen; explanation of the wins and losses still to be written |
| M8: verification | in progress: four core bugs found and fixed; unit tests pass on the two main configurations; full run of every configuration after the RTL freeze |
| M9: Vivado cost | first full round done (table in section 6) |
| M10: report, video (own voice), recorded defense with an AI agent | not started |

## 3. Method of the comparison

- **RSD v1.2.0** with FP, Zba, Zicond and Zicfilp disabled and a fixed memory delay (fluctuation range 1) (D-042). Miss latencies are the same on both cores: I$ 11 cycles per line, D$ 21 cycles.
- **Same programs**: CoreMark, Dhrystone and Embench-IoT 1.0 (15 programs), the same sources, GCC flags and libc on both cores (D-097). Both cores run the same binary; the timed region is the same.
- **Fair IPC** = Δ`minstret` / Δ`mcycle` over the timed region. The instruction counts of the two cores differ by 8 or less in every program.
- **Same instruction stream**: the committed PC stream of the timed region is compared between the cores for CoreMark, Dhrystone and the 13 Embench programs that fit RSD's ROM (`comparison/results/pc-stream.csv`).
- **Code layout matters.** Moving only the code's alignment moved some programs by up to 14 points, and one program (nsichneu) differed by 15 % from layout alone. So MyCPU's Embench is linked at RSD's code addresses (D-100), and every M7 change is measured on three CoreMark layouts (pads 0, 644 and 1280 bytes, D-108).
- **Fast measurement**: a C++ Verilator harness (D-102) runs a program 15 to 20 times faster than the ChiselSim run used at first, and starts every program from clean memory.

## 4. `RsdMatched` against RSD (M6)

Fair IPC, same binaries, RSD's code addresses. Positive means MyCPU is faster.

| Program | `RsdMatched` | RSD | Δ |
|---|---:|---:|---:|
| Dhrystone | 1.4067 | 1.3621 | +3.27 % |
| CoreMark | 0.9588 | 0.9217 | +4.03 % |
| aha-mont64 | 1.2091 | 1.2087 | +0.03 % |
| crc32 | 1.4870 | 1.5704 | −5.31 % |
| edn | 1.6641 | 1.6232 | +2.52 % |
| huffbench | 0.6694 | 0.6496 | +3.05 % |
| matmult-int | 1.3119 | 1.2940 | +1.38 % |
| nettle-aes | 1.1061 | 1.0360 | +6.77 % |
| nettle-sha256 | 0.3799 | 0.3786 | +0.34 % |
| nsichneu | 0.1488 | 0.1487 | +0.11 % |
| qrduino | 0.6284 | 0.5869 | +7.06 % |
| sglib-combined | 0.4954 | 0.4569 | +8.41 % |
| slre | 1.1474 | 0.9288 | +23.53 % |
| statemate | 1.5351 | 1.4664 | +4.68 % |
| ud | 1.1199 | 1.0011 | +11.87 % |
| **Embench geo-mean (13)** | 0.8383 | 0.8003 | **+4.74 %** |

picojpeg and wikisort do not fit RSD's ROM, so Embench is compared on 13 of 15 programs (D-099); both run on MyCPU.

Why some programs are further than 5 % away (D-104: explained, not tuned away):

- **CoreMark** was +12.9 % at first. The cause was RSD's global-history timing: RSD restores the history at write-back and redirects fetch a cycle later, so a wrong-path fetch group shifts it again, and it shifts the history for a conditional branch in the slot after a predicted-taken jump. Both were copied (D-098); the gap went to +4.0 %.
- **nsichneu** (+15 % at first) was code layout only: RSD linked at MyCPU's alignment gives +0.0 %.
- **ud** (+11.9 %): RSD's scheduler. A store that waits for a divide issues early and is replayed; its predicted-dependent load is released at the store's issue and violates, 1478 times. Recorded as an intended difference (D-101).
- **slre** (+23.5 %): the return-address-stack restore and layout explain part of it; the rest (RSD has more mispredicted `ret`s and more decode redirects) is not traced.

## 5. Beating RSD (M7)

CoreMark IPC, mean of the three layouts. Each row is `RsdMatched` plus the named change.

| Configuration | Change | CoreMark IPC | vs RSD |
|---|---|---:|---:|
| RSD v1.2.0 | | 0.9267 | |
| `RsdMatched` | none | 0.9674 | +4.4 % |
| `Tage` | TAGE in place of gshare, same 4096 bits | 1.1102 | +19.8 % |
| `CrossLine` | fetch may span 2 lines | 0.9628 | +3.9 % |
| `TageCrossLine` | both | 1.1240 | +21.3 % |
| `Window` | ROB, IQ, LQ, SQ, registers doubled | 0.8537 | −7.9 % |
| `Width4` | 4 wide, 3 int ALUs | 0.9589 | +3.5 % |
| `TageWidth4` | `Tage` and `Width4` | 1.2130 | +30.9 % |
| `TageWidth4Alu4` | with 4 int ALUs | 1.2234 | +32.0 % |
| `TageWidth4Alu4Slot` | with per-slot branch history | **1.2429** | **+34.1 %** |

What the numbers say:

- **TAGE is the largest single gain** (+14.8 % over `RsdMatched`); width alone gives nothing (−0.9 %) but on top of TAGE it gives +9.3 %: the changes interact (TAGE alone +14.8 %, width alone −0.9 %, independent effects would give +13.8 %, measured +25.4 %).
- **A larger window makes CoreMark slower** (−11.7 %). Cause, confirmed with a control build: after a flush the issue queue returns its entries 2 a cycle, and rename waits for all of them (RSD's rule), so a queue twice as long waits twice as long after every mispredict. The cycle accounting shows the ROB is almost never full, so the window is not the limit on CoreMark.
- **Wider fetch raises mispredicts with gshare** (6584 to 8562 per run), partly because all slots of a group look up with the history from before the group; a per-slot history takes back 42 % of the extra committed mispredicts.

Best configuration chosen on CoreMark alone, committed before Dhrystone and Embench ran for IPC (D-115): `TageWidth4Alu4Slot`.

| Program | RSD | `TageWidth4Alu4Slot` | vs RSD |
|---|---:|---:|---:|
| CoreMark (pad 0) | 0.9217 | 1.2237 | +32.8 % |
| Dhrystone | 1.3621 | 2.1652 | +59.0 % |
| Embench geo-mean (13) | 0.8003 | 0.9870 | +23.3 % |

Slower than RSD on two single programs: crc32 (−4.6 %) and nsichneu (−1.0 %); `RsdMatched` is already behind on crc32 and level on nsichneu.

## 6. Area and timing (M9)

Out of context on `xc7z020clg484-1`, synthesized, placed and routed, without performance counters and without the main memory.

`TageWidth4Alu4Slot` did not fit the chip (55,524 LUTs, 104 %, 31.3 ns after synthesis). The student decided (D-119) to make the best configuration 3 wide, `TageWidth3Alu3Slot`: fetch, rename and commit 3 wide, 3 int ALUs, as a trade-off for area and timing. It was measured on all 19 programs in the same run as CoreMark; the choice was made after the area was known, which is different from the CoreMark-only rule and is stated here for that reason.

| | RSD | `RsdMatched` | `TageWidth3Alu3Slot` |
|---|---:|---:|---:|
| LUT (of 53,200) | 19,696 (37 %) | 33,711 (63 %) | 45,461 (85 %) |
| Flip-flops (of 106,400) | 10,898 | 12,104 | 14,525 |
| BRAM tiles (of 140) | 15.5 | 8 | 8 |
| Clock target | 16 ns | 20 ns | 20 ns |
| Worst slack | +0.282 ns | −4.048 ns | −8.094 ns |
| Fmax (target − slack) | 63.6 MHz (lower bound) | 41.6 MHz | 35.6 MHz |
| CoreMark IPC (three layouts) | 0.927 | 0.967 | 1.191 |
| IPC × Fmax (million instructions a second) | 59.0 | 40.2 | 42.4 |

- **The IPC goal is met**: against RSD, CoreMark +28.5 %, Dhrystone +41.4 %, Embench geo-mean +20.2 %.
- **In IPC × Fmax the best configuration is about 28 % behind RSD**, because its clock is slower (35.6 MHz against at least 63.6 MHz). This is an honest result and will be stated as such in the report.
- Slowest paths are about 80 % routing delay, chains of several modules in one cycle (ROB commit and flush → freed registers → free list → rename → fetch → I$ tag → I$ replacement bits; ROB → LSQ; LSQ load pick → D$ → MSHR → replay → violation record). Cutting them with registers is the current exploration (D-120); each cut is kept only if IPC × Fmax improves.

## 7. Verification and the errors it found

- 49 co-simulation tests (all of rv32ui, rv32um and one own test for `fence.i`): every commit is compared with Spike (PC and all registers), and a second leg checks RSD against Spike on the same ELF.
- CoreMark, Dhrystone and all 15 Embench programs commit the same as Spike, instruction by instruction, on `RsdMatched` and `TageWidth4Alu4Slot`.
- **A load-store-queue error that only one program showed.** huffbench committed other instructions than Spike from commit 285972 on. A committed store stays in the store queue until the D$ takes it; if that takes until the ROB has gone round twice, its tag belongs to a younger instruction, and the queue matched on the tag only, so the younger store overwrote address and data of the old one. It had been in the LSQ since the first version, in `RsdMatched` too, where no program hit it. Now a committed entry does not match; a unit test fails without the fix. After the fix every configuration was rebuilt: CoreMark cycles unchanged on all 57 runs.
- **Four more core errors** fixed in M8: access-fault handling, ROB undo order, `minstret` after `mcountinhibit`, and a replay livelock.
- ACT4, random programs against a golden model, rv32emu comparison and Verilator lint scripts exist; every configuration runs through all of them after the RTL freeze.

## 8. Decisions

Every decision is recorded with its options, the proposer and the decider in `decision.md` (D-001 to D-120). The ones that shaped the results:

| ID | Decision |
|---|---|
| D-042 | Freeze RSD: FP and Z* off, fixed memory latency |
| D-084 / D-085 | Match RSD first, then ablation; "level" means within 5 % IPC |
| D-087 | Replay by valid bit, as RSD's source (the spec's description of RSD differs) |
| D-096 | `RsdMatched` uses RSD's divider (early termination) |
| D-097 | Same binaries on both cores |
| D-098 | Copy RSD's branch-history timing (CoreMark +12.9 % to +4.0 %) |
| D-100 / D-101 | Embench at RSD's code addresses; ud kept as an intended difference |
| D-102 | C++ Verilator harness for all IPC numbers |
| D-103 / D-105 / D-108 | Three code layouts; choose on CoreMark alone |
| D-115 / D-119 | Best configuration: `TageWidth4Alu4Slot`, then `TageWidth3Alu3Slot` for the chip |
| D-117 | Schedule: RTL freeze on 2027-01-05, report and video 1/9 to 1/17 |
| D-120 | Cut the long single-cycle chains for a higher clock (exploration) |

## 9. Schedule

| Dates | Work |
|---|---|
| 12/21 to 12/27 | caches and BTB into BRAM, first Vivado run (done early), timing cuts |
| 12/28 to 1/4 | further performance changes chosen from area and timing |
| 1/5 | RTL freeze, only bug fixes after it |
| 1/5 to 1/8 | every listed configuration through all tests; IPC and Vivado again |
| 1/9 to 1/17 | report, this log, the video (own voice) and the recorded defense |
| 1/18 | spare |

## 10. AI usage

The RTL, tests and scripts were written with AI coding agents (Cursor and Claude Code) under the student's decisions: each non-trivial choice in `decision.md` lists who proposed it and who decided it. Every result in this log comes from a run that can be repeated from the repository (commands in `docs/ooo-harness.md`, `comparison/results/m9-vivado.md`). The course's AI disclosure will be completed with the final report.

## Development log

Entries are in date order; the newest is at the end.

### 2026-12-08 to 12-09: baseline and the comparison method
- RSD v1.2.0 freeze (D-042): random memory latency had made the branch-predictor results noise; with a fixed latency the earlier "wins" of two predictor ideas disappeared.
- Pad noise measured at about ±2.1 % (D-044): a code shift alone changes IPC by that much, which is why layouts are controlled from now on.
- Embench: all 15 programs run on RSD with its own libc; with the same libc as MyCPU (D-097) 13 fit RSD's ROM.
- TAGE experiment inside RSD: the first version was 15 % *worse* than gshare on CoreMark ×10; a software model of the same predictor was much better (D-047), which located a latency bug in the Verilog; the fixed version gained 13.8 % (D-048).
- M1 to M3: parameterized skeleton, fetch / decode / rename, ROB and CSRs; the co-simulation gate (rv32ui and rv32um against Spike, 1 to 1) passed on 12-09.

### 2026-12-10 to 12-13: co-simulation and the back end
- Two real errors found by rv32ui `jalr`: a second flush during a ROB undo walk restarted from the tail and skipped records; a slot behind an unpredicted `jalr` redirected the front end. Both fixed with regression tests.
- RV32M units, then CSR / trap / `mret` serialization at the ROB head (D-075).
- All 48 co-simulation tests pass against Spike and RSD.

### 2026-12-14 to 12-18: matching RSD's structure
- Back end split into RSD's stages, five issue lanes, RSD's front-end stages, interleaved select, issue-queue free list, valid-bit replay, devices, caches (I$ NRU, D$ tree-LRU with MSHRs), `fence.i`.
- Latencies measured on both cores with one probe program: ALU, load, multiply and `jal` equal.
- RSD's QuickDivider copied (D-096).

### 2026-12-19: the comparison harness and the gaps
- Embench gap traced: nsichneu is layout, ud is RSD's scheduler, slre is partly return-stack restore.
- Measurement speed: one Embench pass of MyCPU took about 9 hours in ChiselSim. A C++ Verilator harness is 15 to 20 times faster, with identical timed cycle counts on four programs (CoreMark, Dhrystone, ud, slre; D-102), and it starts every program from clean memory, which removed a 0.5 % run-order effect on slre.

### 2026-12-20: M7 results and the LSQ error
- Sweeps run on three layouts each. Best configuration chosen on CoreMark alone: `TageWidth4Alu4Slot` (+34.1 % on CoreMark).
- huffbench exposed the LSQ tag-reuse error (section 7). All configurations rebuilt and rechecked.
- Cycle accounting, event counters and Kanata samples (RSD, `RsdMatched`, the best configuration) for the same point of CoreMark.
- M8: four more core errors fixed; golden model, random programs, ACT4, rv32emu and lint scripts added.

### 2026-12-21: area and timing
- Caches into block RAM, register file, queues and predictor tables into LUT RAM, with the same cycles in the timed regions.
- First place and route on the xc7z020: RSD 63.6 MHz or more, `RsdMatched` 41.6 MHz, `TageWidth3Alu3Slot` 35.6 MHz. The 4-wide core does not fit the chip, so the best configuration becomes 3 wide (D-119).
- IPC × Fmax puts the best configuration 28 % behind RSD: the clock, not the IPC, is the problem now. D-120 starts cutting the long single-cycle chains: freed registers usable a cycle later, I$ replacement bits written a cycle later, a load's wait on an older store from the last cycle's state, branch results training the predictor a cycle later. Each cut is being measured in IPC and Fmax; results will be added here.
- This log was started on HackMD.

### 2026-12-22: more timing cuts, a deeper load pipeline, and the move into the MyCPU fork
- RSD's Fmax is now measured at tighter clock targets too (D-122), so the comparison is no longer against a lower bound: RSD's IPC × Fmax is 71.1.
- More cuts that keep every cycle (D-123): the D$ miss state taken from an age register, the violating load's PC and history read a cycle later, the flush applied to the oldest fault only after the age comparisons, the LSQ entries of a rename group placed without waiting for this cycle's dispatch, and the flush of a violation checked a cycle later from registers. All 19 programs take the same cycles as before; Spike, the 49 co-simulation tests and the unit tests pass. `TageWidth3Alu3Slot`: 19.74 ns, 50.7 MHz (19 ns target), IPC × Fmax 60.7, **85 % of RSD**.
- Tried a load pipeline one stage deeper (D-124): every program runs correctly, but CoreMark IPC drops 7.5 % and the best clock is 19.4 ns, 51.6 MHz, so IPC × Fmax falls to 57.1. **Worse than the committed design; not kept.** The slowest paths are now the I$ hit through the predictor tables to the next PC, and the load pick through the store-queue compare to the D$ request.
- Next (D-125): two ideas of our own. A two-speed load: a predictor says which loads may take bytes from a store; the others skip the store-queue check on their path and are checked a cycle later, and a wrong guess recovers like an ordering violation. Then a front end decoupled by a fetch target queue. Each is kept only if IPC × Fmax improves.
- The project moved into the student's MyCPU fork as `6-ooo/`, on a branch `ooo` (D-126). All 191 commits were replayed with messages that follow the fork's commit rules; each names its original commit and quotes its message, and the original co-author lines (which AI tool took part) were kept. The files the task names (`docs/ooo-harness.md`, `docs/ooo-configs.md`, `results/`) are at the top of the fork. The course's hash-chain and commit-message checks pass locally; pushed on the same day, after the Markdown tidy-up below.
- Before the first push, the student sorted the notes into public and local ones (D-127). Eight working notes (the agents' progress page, two early drafts, the reading list and similar) stay local and were taken out of the history, which had not been pushed; the 8 replayed commits that had changed only the progress page were left out. The three design notes that were mostly in Chinese (architecture, branch prediction, ideas) are now in English.
- The table in section 6 still shows the first run of 12-21; it will be updated when the results file has the new runs.
- Markdown tidied before the first push (D-128): the readme is now a single entry point (results, organization, map, build); an index groups the result tables; `docs/03` has a status table and says plainly that the best configuration (`TageWidth3Alu3Slot`) has not yet been through the whole verification list, which is still to be run after the RTL freeze; the weekly notes are caught up, with the AI-use counts per day taken from the commit trailers. The 22 small RSD result files were not merged because ten scripts write them.
- **The spec was updated on 12-22.** The cost step is now fixed: a 10 ns target with Vivado's default strategies, frequency = 1 / (10 − worst slack), throughput = CoreMark IPC × frequency. Store-to-load forwarding must take each byte from the youngest older store, partial overlaps included, so forwarding from one store only (RSD's way) is not allowed. With this flow (`results/synth.csv`, D-134): RSD 72.7 MHz, throughput 67.4; `RsdMatched` 47.3 MHz, 45.8; `TageWidth3Alu3Slot` 45.9 MHz, 55.0, i.e. **82 % of RSD**.
- Each load and store now carries its own LQ / SQ entry instead of being found by ROB tag (D-135, as RSD does): every cycle the same, 1,072 LUTs fewer.
- Where the clock is lost: grouping the worst path to every endpoint shows five separate families of paths at 17 to 21 ns already in `RsdMatched` (the flush from the ROB head, the store at the SQ head to the D$, the load to the wakeup of its dependents, the replay queue to issue, the front end); RSD has none above 13.4 ns. Our paths have about 23 logic levels against RSD's 16. The student decided (D-136) that `RsdMatched` must first come close to RSD's clock, so that the gains of the wider configurations count.
- First cut (D-136): a trap, a fetch again and an interrupt start their flush a cycle after they are seen, as RSD recovers a cycle after commit. Every cycle the same; `RsdMatched` 21.12 → 19.76 to 20.56 ns.
- Module by module after place and route (D-137), `RsdMatched` has 32,951 LUTs against RSD's 20,425; the issue queue and scheduling are about the same size, the difference is in how state is stored around them (RSD keeps it in LUT RAM or block RAM). Two changes that keep every cycle: the D$ dirty and replacement bits in LUT RAM, one bank for each writer combined by XOR (−1,249 LUTs), and the ROB entries in use told from the head and tail pointers instead of a valid bit in each entry (−881 LUTs). Spike, the unit tests and co-simulation pass. Two runs of almost the same design differ by 1.7 ns after place and route, so single cuts are judged by area and logic levels, and the clock by the spec's single run.
- In progress (D-138): the load that reads the D$ now comes from registers only (the one that executed in the last cycle, or one chosen from the LQ in the last cycle), so nothing of the 16 LQ entries is on that path. First run: **`RsdMatched` 17.19 ns, 58.2 MHz**, 30,025 LUTs, but CoreMark IPC −0.5 % on `RsdMatched` and −3.3 % on `TageWidth3Alu3Slot`. A fix (the older of the two loads starts first) is being measured; not committed yet.
- Two decisions on the spec change (D-132, D-133; the numbers D-129 to D-131 were already used on the `ftq` branch). The best configuration stays the 3-wide `TageWidth3Alu3Slot`: the spec's rule, the highest CoreMark IPC alone, would pick `TageWidth4Alu4SlotWindow` (1.2476), which does not fit the xc7z020, and `docs/ooo-configs.md` states the difference and the reason. `mhpmevent` becomes 8 bits: done in the RTL, the unit tests and the ACT4 setup; the ACT4 tests and the whole verification list still have to be run again. The other gaps against the new spec (the 60 KiB ROM in `shared.ld`, a `6-ooo/Makefile` and a `sim/` harness, the layout of `results/`, retire log v3, `rv32emu`, a 10 ns target for Vivado) are listed and not decided yet.
- The load change of D-138 is done (two fixes: a retried load is chosen from this cycle's store state, and a load that waits for a miss can be chosen a cycle before its line is ready). CoreMark IPC 0.9677 → 0.9646 on `RsdMatched` and 1.1976 → 1.1864 on `TageWidth3Alu3Slot`; Spike, the unit tests and co-simulation pass on both.
- The student set the goal for every kind of configuration (D-139): the 2-wide `RsdMatched` close to RSD, the 3-wide stably above RSD, the TAGE configurations above RSD, all in the spec's throughput.
- Spec flow after today's changes (CoreMark IPC × frequency; RSD 67.4):

| | period | MHz | LUT | CoreMark IPC | throughput | of RSD |
|---|---:|---:|---:|---:|---:|---:|
| `RsdMatched` | 17.13 ns | 58.4 | 30,205 | 0.9646 | 56.3 | 84 % (68 % this morning) |
| `Tage` | 17.23 ns | 58.0 | 32,609 | 1.0978 | 63.7 | 94 % |
| `TageWidth3Alu3Slot` | 20.36 ns | 49.1 | 41,692 | 1.1864 | 58.3 | 86 % (82 % this morning) |

- None is above RSD yet. The 3-wide's slowest path is now the I$ (last address → line RAM address), not the load. In `RsdMatched` several families sit at 16.4 to 17.0 ns: the choice of the retried load from the store state, the age comparison for the oldest fault in the ROB, the store-forward check of the load in MA, the issue queue to wakeup, and the front end. Next: cut these one at a time, measuring all three configurations each time.
- More cuts the same evening, each keeping every cycle on all 19 programs, each checked against Spike, the unit tests and co-simulation:
  - 3-wide: the history of each fetch slot takes the slots before it as valid (when a slot is valid, all before it are; when it is not, its prediction is unused), so the I$ hit of a second line is no longer on the way from the history to the TAGE index and the next fetch address. `TageWidth3Alu3Slot` 20.36 → 18.64 ns (53.7 MHz), throughput 63.7, 94 % of RSD.
  - ROB: the oldest fault is chosen by comparing every pair at once instead of a chain of compares.
  - LSQ: "an older store has no address yet" is kept as one bit for each pair of load and store, written when the load is allocated and cleared when the store gets its address, instead of a search from the SQ head.
  - LSQ: an ordering violation is reported from MA instead of MT (the compares are kept in registers, the oldest violating load is found in the next cycle), and the core takes it one stage later, so it is acted on in the same cycle.
  - `RsdMatched`: **16.61 ns, 60.2 MHz** (17.13 before these, 21.12 this morning), throughput 0.9646 × 60.2 = 58.1, 86 % of RSD. The LSQ families are down to 15.5 ns; the slowest are now the issue queue and replay queue to the register ready bits (16.5 ns) and the front end (15.7 ns).
- Tried and not kept: computing the next fetch address for both cases of the second line's hit (four fewer logic levels, but that run was 2 ns slower everywhere on the chip).
- Spec flow on the other two designs with these cuts: `Tage` 16.76 ns, 59.7 MHz, throughput 65.5, **97 % of RSD**; `TageWidth3Alu3Slot` 19.09 ns, 52.4 MHz, 62.2, 92 % (its front end is now the slowest part).
- One more cut that keeps every cycle: the replay queue's head group is read from its RAM a cycle ahead into registers. `RsdMatched` 16.33 ns, **61.2 MHz**, throughput 59.0, 88 % of RSD. The slowest path now starts at the register of loads still waiting for data and goes through the replay queue's wait check to the register ready bits.

### 2026-12-23: three more cuts in the replay queue and the LSQ; `Tage` passes RSD
- Three cuts that keep every cycle on all 19 programs; Spike, the unit tests and co-simulation pass on `RsdMatched` and `TageWidth3Alu3Slot`:
  - Replay queue: whether a source of the head group still waits for a load is looked up a cycle ahead. The register of waiting loads gives next cycle's value, and the load that sets or clears a register in this cycle is kept as its register number and compared when used. A first try that read the whole next value was also cycle-exact but slower (17.07 ns), because the load reply then drove a 64-to-1 select.
  - Replay queue: the valid bits of the head group and its wait interval are kept in registers, written from next cycle's head, with an assertion that they equal the entry they copy.
  - LSQ: the older stores of a load are found when the load is chosen and kept as a row of bits, instead of comparing ages when it reads the D$; an assertion checks the row against the age compare.
- Spec flow (RSD 67.4):

| | period | MHz | LUT | CoreMark IPC | throughput | of RSD |
|---|---:|---:|---:|---:|---:|---:|
| `RsdMatched` | 15.91 ns | 62.8 | 30,973 | 0.9646 | 60.6 | 90 % |
| `Tage` | 16.07 ns | 62.2 | 33,261 | 1.0978 | 68.3 | **101 %** |
| `TageWidth3Alu3Slot` | 19.64 ns | 50.9 | 43,860 | 1.1864 | 60.4 | 90 % |

- `Tage` is above RSD for the first time. The 3-wide is 0.55 ns slower than yesterday without a change in its front end; place and route varies by about 1 ns, so this is likely noise. Its slowest path is the fetch PC register to the I$ address, which is the next cut. In `RsdMatched` the slowest families are now the front end (15.6 ns), the replay queue wait check through issue to the register ready bits (15.5 ns) and the front end to the issue queue (15.4 ns); the store-queue path of the load is no longer among the ten slowest.
- Four more cuts the same day, each keeping every cycle on all 19 programs and passing Spike, the unit tests and co-simulation:
  - Fetch (when it reads two lines): the address of each slot is kept in a register set with the line, and the TAGE tables fold the history for each count of earlier branches before the BTB answers, so the BTB only picks the index.
  - Replay queue: the sources of the next head group are compared with the register numbers that become pending or ready when the group is read; only their valid bits are left for the cycle of use.
  - LSQ: the SQ entries holding the word of each load candidate are found when it is chosen (with the store addresses written in that cycle), so no address compare is left between the choice and the answer.
  - Fetch: the next fetch address no longer waits for this cycle's I$ hit (it is used only when the group leaves), and the address after each slot is added from registers. The front end loop goes from 26 to 20 logic levels.

| | period | MHz | LUT | CoreMark IPC | throughput | of RSD |
|---|---:|---:|---:|---:|---:|---:|
| `RsdMatched` | 15.35 ns | 65.1 | 33,048 | 0.9646 | 62.8 | 93 % |
| `Tage` | 15.49 ns | 64.6 | 33,863 | 1.0978 | 70.9 | **105 %** |
| `TageWidth3Alu3Slot` | 17.74 ns | 56.4 | 44,393 | 1.1864 | 66.9 | 99 % |

- The slowest path of `RsdMatched` is now the issue loop itself: the replay queue's pop through the issue queue's choice and payload to the register ready bits (15.4 ns).
- Two more cuts that keep every cycle (Spike, unit tests and co-simulation pass): the address of the store at the SQ head is kept in a register, so the D$ tag read of the drain no longer starts from a choice among the 16 entries (store drain paths about 0.4 ns shorter, 935 LUTs fewer); and the address of the second line of a fetch request is kept from the request, so its I$ tag read no longer starts behind an adder.
- **`TageWidth3Alu3Slot` is now above RSD**: 17.43 ns, 57.4 MHz, throughput 1.1864 × 57.4 = 68.1, 101 % of RSD. `Tage` was at 105 % before these two cuts.
- The IPC has not changed in any of today's cuts; all of the gain is the clock. The student noted that `Tage` (2 wide) has a higher throughput than the 3-wide design, since going 3 wide adds 8 % IPC and costs 13 % of the clock; which configuration is the best one stays the student's decision. The issue queue's choice is left for the student to write by hand (D-086), later.
- Looked at why the 3-wide gains so little: on CoreMark it commits fewer than 3 in 29 % of its cycles and its ROB head waits for a result in 28 %; across the suite its IPC over `Tage` ranges from −0.4 % (statemate) to +23 % (dhrystone, edn), so the gain depends on the program. Its paths have the same logic levels as the 2-wide ones but are 1.5 to 2 ns slower: with 83 % of the LUTs used, the routing is longer.
- A supplementary view over the 15 programs with an RSD side (geometric mean of IPC × frequency): RSD 60.9, `RsdMatched` 90 %, `Tage` 99 %, `TageWidth3Alu3Slot` 96 %. CoreMark favours our designs, as our IPC lead is larger there (`Tage` +18 % against +12 % over the suite). The spec's metric stays the main one.
- Two more cuts that keep every cycle: the replay queue makes its compares for the pushed group and for the RAM entry and chooses the results (the path from register read into the replay queue 15.8 → 13.7 ns), and a waiting device read keeps its row of SQ word matches (load answer to register ready, 18 → 14 logic levels). Spec flow on this version: `RsdMatched` 15.56 ns, 92 %; `Tage` 15.94 ns, 102 %; `TageWidth3Alu3Slot` 17.60 ns, 100 %. The ten slowest families of `RsdMatched` now lie between 14.3 and 15.5 ns, and one design varies by 0.5 to 1 ns from run to run, so single cuts no longer show in the total.
- Three more cuts that keep every cycle: the instruction cache finds for each way which words go through rename alone, so the fetch loop no longer decodes after the hit; each load queue entry keeps a device bit, written with its address; and with a history for each slot the TAGE tables are read for each number of earlier branches, with the target buffer only choosing among the predictions. Spec flow now: `RsdMatched` 14.92 ns (67.0 MHz, 96 % of RSD on CoreMark and on the suite), `Tage` 15.05 to 15.54 ns over two runs (105 to 108 %; 99 to 102 % on the suite), `TageWidth3Alu3Slot` 16.87 ns (59.3 MHz, 104 %; 99 % on the suite). The slowest path of all three now runs from the replay queue through the issue queue to the register ready bits.
- Took stock against RSD and turned to area, since all three designs were only level with RSD over the suite and `RsdMatched` used 1.59 times its LUTs. (RSD's paper gives 95.3 MHz and 15,379 LUTs, but synthesized with Synplify and without the caches; under the spec's flow the same RSD reaches 72.7 MHz with 20,425 LUTs.) First area cut, with every cycle kept: the store data moves from the SQ entries' flip-flops into LUT RAM, once as written for the head and once for each byte lane, read for forwarding at the store that lane chose. `RsdMatched` 31,071 LUTs (−1,437), 14.46 ns, 69.2 MHz, 99 % of RSD on CoreMark and on the suite; `Tage` 67.4 MHz, 110 % and 103 %; `TageWidth3Alu3Slot` 60.9 MHz, 107 % and 102 %.
- Synthesized `RsdMatched` once without flattening the hierarchy, so that each module's area is its own (with flattening, Vivado moves logic across module boundaries). Two tries were not worth keeping: dropping the PRF bits that make a register read 0 before its first write (−189 LUTs, and a reset would no longer clear the registers) and sharing the ALU's adders and compares (−40 LUTs; Vivado shared most of them already). Kept: the instruction cache's replacement bits move from flip-flops into LUT RAM, cleared with the tags after a reset or a flush, every cycle the same. `RsdMatched` 30,835 LUTs, `Tage` 32,119 (−1,254), `TageWidth3Alu3Slot` 42,506 (−1,153; it reads two lines a cycle). The clocks of this run (68.2, 64.0 and 60.2 MHz) are within the run-to-run noise of the last one.
- Compared the area with RSD module by module (both synthesized without flattening): the largest gaps are the LSQ (4,767 against 2,173 LUTs), the register file, bypass and pipeline registers (8,566 against 4,435), the D$ (2,849 against 1,246) and the ROB (2,085 against 1,122). RSD keeps more in block RAM (15.5 tiles against our 8). The student chose to move the D$ tags and the predictor tables into block RAM first.
- Block RAM answers a cycle after its address, so each table is read with the address of the next cycle, and a write in the cycle before a read is passed around the memory; where that address depends on signals that settle late (whether the fetch group leaves, whether a new line comes), each case reads its own copy and a register picks one after the memory. The BTB, the gshare table and the TAGE base table, then the D$ tags (store, load with its two candidates, and each MSHR), moved this way. Every cycle stays the same on all 19 programs; Spike, co-simulation and the unit tests pass, and asserts compare each block RAM read with the old memory in simulation. Spec flow: `RsdMatched` 29,374 LUTs (−1,461), 66.1 MHz, throughput 63.8, 95 % of RSD; `Tage` 30,251 (−1,868), 67.3 MHz, 73.9, 110 %; `TageWidth3Alu3Slot` 39,772 (−2,734), 62.1 MHz, 73.7, 109 %. The clocks moved within the run-to-run noise, so the gain is area.
### 2026-12-24: bringing the timing and area cuts to `ooo`, and preparing the oldest-first select
- Brought the verified timing and area cuts of 12-22 to 12-24 from the local `ftq` branch onto `ooo` and pushed `origin/ooo` (63 commits since the first push; the hash chain, commit-message checks and unit tests pass).
- Recorded D-140: when the student writes the oldest-first select by hand (D-086, age matrix of D-022), RSD's interleaved picker stays as the default behind `CoreConfig.selectPolicy`, so each policy can be measured on IPC and on the spec's Vivado flow without losing a working baseline.
- The student wrote both oldest-first selects by hand: a 16 x 16 age matrix in flip-flops, written only when an entry enters the queue (its row cleared, its column set from the valid entries, then the order of the entries that enter in the same cycle); `oldestInterleaved` takes the oldest ready entry of each of RSD's interleaved groups, `oldestFirst` the oldest of the class, then the oldest of the rest. An assert compares every pair of valid entries with their ROB tags, and the random test of `IssueQueueSpec` (4,000 cycles with flushes) runs each policy against a model; a deliberately broken column write and a missing exclusion of the earlier grant were both caught (D-141).
- Measured on the 19 programs and with the spec's flow (D-141). IPC rises on every configuration: CoreMark `RsdMatched` 0.9646 to 0.9764 (`Oldest`) and 1.0342 (`OldestFirst`), `TageWidth3Alu3Slot` 1.1864 to 1.2188 and 1.2685; Dhrystone and the Embench geo-mean rise too. The clock falls: 66.1 to 62.8 and 56.1 MHz, 62.1 to 58.5 and 45.1 MHz; the worst path of all four now runs through the choice into the register ready bits, and `oldestFirst` chains the grants of a class (22.2 ns on the 3-wide). Throughput (CoreMark IPC x MHz): 63.8 to 61.4 and 58.0, 73.6 to 71.4 and 57.2, so RSD's picker is still ahead; the table is in `comparison/results/m9-vivado.md`.
- The student then halved the age matrix: only the 120 bits below the diagonal are stored and the other half is read as the opposite (the update is written cell by cell from the one-hot slot masks). The assert and the random test of the three policies pass on the 2-wide and the 3-wide, and every cycle count of the 19 programs is the same as with the full matrix. Spec flow, single run: flip-flops fall by 74, 8, 65 and 133 on the four configurations; LUTs and clock move within the run-to-run spread. Throughput (CoreMark IPC x MHz): `RsdMatchedOldest` 63.5 (RSD's picker 63.8), `TageWidth3Alu3SlotOldest` 74.1 (RSD's picker 73.6, level within the spread), `OldestFirst` 59.7 and 60.9.
- Pushed `origin/ooo` from `c773e3d` to `fca1d84` (4 commits: both selects, the assert and the three-policy test, the half matrix, the records); the default policy's hardware is unchanged, so every earlier result still holds. Hash chain, commit-message checks and the unit tests pass.
- Looked at the slowest paths of the four oldest-first configurations (D-142, D-143). All run: ready bit or replay queue, the choice, the read of the whole uop from the LUT RAM at the chosen entry (fan-out 270 to 344, 3.8 to 3.9 ns), then the wakeup of the dependents and the kill check of the IS stage. The wakeup and the kill check need only the destination register, the ROB tag and three flags, so they now come from the issue queue's flip-flops by the chosen entry (8 more flip-flops per entry), and the replay queue's block is applied to what was chosen instead of to every entry's ready bit. Every cycle of the 19 programs is the same on six configurations; an assert compares the fields with the RAM, and the random test sets the block. Spec flow, single run: `RsdMatched` 15.13 to 14.65 ns (throughput 63.8 to 65.9, 98 % of RSD), `TageWidth3Alu3Slot` 16.11 to 15.39 ns (73.6 to 77.1, 114 %), `RsdMatchedOldest` 15.37 to 14.77 ns (63.5 to 66.1, 98 %), `RsdMatchedOldestFirst` 17.33 to 17.06 ns, `TageWidth3Alu3SlotOldestFirst` 20.82 to 20.07 ns; `TageWidth3Alu3SlotOldest` 16.44 to 16.72 ns, within the spread. Spike compare on all 19 programs (`RsdMatched`, `TageWidth3Alu3SlotOldestFirst`), the 49 co-simulations and the golden model on Dhrystone pass on both `RsdMatched` and `TageWidth3Alu3Slot`. The golden model on the 12 random programs fails on 8 of them, with the same records and cycles before and after this change: it began with commit 0548167 (traps and interrupts a cycle later, D-136; the same three programs pass on its parent), so `ooo` has had it since 12-22. Not pushed yet.

### 2026-12-25: the random programs pass again
- Found the cause of the 8 failing random programs: since D-136 the core takes the interrupt it saw in the previous cycle and records that cause, but the CSR file wrote the cause of the cycle the interrupt is taken into `mcause` and the vector. A software interrupt, set by a store to the CLINT that has just retired, can arrive in between: the record said 7 (timer) and the handler read `0x80000003` (software).
- Recorded D-144: the trap port carries the cause the core registered, and the CSR file uses it for `mcause` and the vector; its assert now asks for that interrupt to have been requested in the previous cycle. Not chosen: taking the interrupt only when the request has not changed, because that puts the CSRs back in front of the flush (the slowest path that D-136 removed).
- Results: the golden model passes 12 of 12 random programs on `RsdMatched` and `TageWidth3Alu3Slot`; every cycle of the 19 programs is the same on both; Spike agrees on all 17 programs it checks on both. `scripts/verify-config.sh` passes every step on `RsdMatched`, including act4 (101 of 101, with the `InterruptsSm` tests) and the unit tests.
- Found on `TageWidth3Alu3Slot`, not from this change: act4 98 of 101 (`Fetch`'s `slot PC register` assert in `ExceptionsSm-00` and two `InterruptsSm_priority` tests) and 7 unit tests in 4 specs fail the same way at `c773e3d` or at the commit before the fix. Some of the unit tests look as if they expect 2 lanes (one checks an interrupt "between the two slots"); both are still to be looked at. Commit `a3e0741` on the local `iq-wake` branch, not pushed yet.
- Investigated and fixed both on `TageWidth3Alu3Slot` (D-145, commit `aafa059`): with `fetchMaxLines > 1`, `Fetch`'s per-slot PC registers kept the low two bits of `redirect.target` while the check and the single-line path dropped them, so a decode redirect on a misaligned jump (`ExceptionsSm-00`, `InterruptSpec` `t10`, whose simulator stop also took down `t11` and `t12`) or on wrong-path data after `.text` (`0xfffebeef` at `0x80004000` in both `InterruptsSm_priority` tests) tripped the assert. `Fetch` now clears the low two bits of `redirect.target` (zero logic and zero delay), `FetchCrossLineSpec` checks a 2-byte-aligned redirect, and the four remaining unit-test failures were all 2-wide assumptions or test bugs (`RobSpec` integer division `8 / 3 = 2`, `CounterSpec` trailing spin jump retired in the same 3-wide cycle as `checkPc + 4`, `InterruptSpec` `slot == 1` instead of `slot > 0`, and `BackendPipeSpec` `t6`'s 32 `nop`s wrapping the 16-entry free list onto `(15, 0, 1)` so `rsdInterleaved` starved slot 15 on lane 0). Every cycle of the 19 programs is unchanged on `RsdMatched` and `TageWidth3Alu3Slot`, and `scripts/verify-config.sh` now passes every step on `TageWidth3Alu3Slot` too (act4 101 of 101, golden, random 12 of 12, rv32emu, co-simulation, unit tests).
- Pushed `origin/ooo` from `fca1d84` to `057bc31` (7 commits: the wake fields from the entries and the replay block applied to the choice, D-142 and D-143; the interrupt cause, D-144; word-aligned redirects and the four unit-test fixes, D-145; the log entries). Before the push: `scripts/verify-config.sh` passes every step on `RsdMatched` and `TageWidth3Alu3Slot`, every cycle of the 19 programs is the same, `CsrFileSpec` and `ElaborateSpec` pass on the tip and the hash chain verifies.
- Measured the run to run spread of the Vivado flow (D-146): one synthesis per configuration, place and route at 9, 10 and 11 ns. `TageWidth3Alu3Slot` `Tmin` 16.537, 16.824, 16.923 ns (spread 0.39 ns); `TageWidth3Alu3SlotOldest` 16.287, 16.956, 16.552 ns (spread 0.67 ns); the means differ by 0.16 ns. So a clock difference under about 0.7 ns between two configurations cannot be read from one run. Throughput (CoreMark IPC x MHz) 70.11 to 74.83 in all six runs, above RSD's 67.4; `Oldest` is higher than the picker at each of the three targets. (WSL was overloaded by three parallel Vivado runs twice; the runs were redone one at a time.)
- Measured what the issue queue's return wait after a flush costs (D-146, 19 programs, same cycles on the unchanged base): CoreMark +4.2 % / +4.1 % / +3.9 % on 2 lanes (return 4, return 8, no wait) and +2.7 % / +4.5 % / +3.3 % on 3 lanes; 32 entries at the same wait +0.9 %. So the wait is worth 3 to 4.5 % on both widths, and the 3-wide core's modest gain over 2-wide (1.1102 to 1.1864, +6.9 %) is not mainly this, and not the lane balance of 16 entries. RSD's rule stays until the student decides; Spike, co-simulation and the LUT and clock cost of the variants are still to do.
- Pushed `origin/ooo` from `057bc31` to `98e8973` (2 commits: the log of the earlier push and D-146, the spread and the return-wait measurements). Base cycles on the 19 programs unchanged; `IssueQueueSpec`, `ElaborateSpec`, `CsrFileSpec` pass.
- Decided (D-147): `RsdMatched` keeps RSD's wait for the issue queue's return after a flush; `Tage` and every configuration built on it does not wait ("we want to beat RSD, so differing from it is normal"). CoreMark IPC `Tage` 1.0978 -> 1.1332, `TageWidth3Alu3Slot` 1.1864 -> 1.2259 (+3.3 %), `Oldest` 1.2188 -> 1.2595, `OldestFirst` 1.2687 -> 1.3162. `verify-config.sh` passes every step on `Tage` and `TageWidth3Alu3Slot` (act4 101 of 101), Spike the same on 17 of 17. One Vivado run of `TageWidth3Alu3Slot` at 10 ns: 16.258 ns (61.5 MHz, within the measured spread), 41,397 LUTs (+983, cause not analyzed), CoreMark IPC x MHz 75.4, 112 % of RSD.
- Three tests assumed the wait: `BackendPipeSpec` `t6` (14 cycles instead of 16; the ROB walk now sets when rename goes on), `IssueQueueSpec` (its random test now runs every select with and without the wait), and `InterruptSpec` `t2`, `t3` (the faster core used up the 1500-cycle program before 40 interrupts; now 2000).
- Pushed `origin/ooo` from `98e8973` to `3329dbc` (D-147 with its tests and test logs).
- Looked at the new worst path of `TageWidth3Alu3Slot` (D-147 run, 10 ns): decode valid -> front-end occupancy -> `takeIrq` -> the flush decision -> IQ enqueue valid -> free-list slot -> write enable of the IQ entries (17 levels, 84 % routing). It is not new: before D-147 the same family was second (-6.65 ns at 10 ns, -5.82 ns at 11 ns). Of the 3000 worst endpoints, 628 are within 0.5 ns of the worst; the next families are the I$ last address to the fetch slot PCs (0.02 ns behind), the replay queue head (0.13), the SQ head to the retried load (0.16), the replay queue to EX (0.23), the PRF ready bits to RR (0.29). So one cut alone cannot show in the clock beyond the 0.4 to 0.7 ns spread.
- Decided and done (D-148, the student chose both cuts): the interrupt is taken from a register (seen only when no I$ line arrives in that cycle, so the pipeline is still empty one cycle later; the old check is now an assert), and the IQ writes an entering group without waiting for the flush decision (a flush kills the whole DS group, so it only keeps the valid bits clear and the free list in place). Every cycle of the 19 programs and the interrupt timing of the 7 interrupt tests are unchanged; `verify-config.sh` passes every step on `RsdMatched` and `TageWidth3Alu3Slot`.
- Vivado after D-148: `TageWidth3Alu3Slot` 15.718 / 15.000 / 15.489 ns at 9 / 10 / 11 ns (16.537 to 16.923 ns before D-147: about 1.4 ns better, more than the 0.4 to 0.7 ns spread), 40,429 to 40,482 LUTs, CoreMark IPC x MHz 77.99 to 81.73 = 116 to 121 % of RSD. `RsdMatched` 14.821 ns, 65.08 = 97 % (unchanged within the spread). My estimate that one cut could not show was wrong: the replay queue and LSQ paths next in line also started from the decode valid bits through the interrupt check. The worst path is now the LQ's tags to the restart of a load.
- Pushed `origin/ooo` from `3329dbc` to `8908e49` (D-148 and the log of the earlier push).
- Found and fixed a bug of the repository's hooks (commit `e304abb`, not pushed yet): the pre-push hook runs `scripts/check-prereq.sh`, whose scratch repository was the real one because a hook has `GIT_DIR` set; each push today set the repository's user name to `t` and made a stray commit ("Subject line here") on the checked-out branch. Reproduced in a scratch clone (old: a commit by `t` and the name set; fixed: nothing changed). The identity is restored; the stray commits were never pushed, but 4 commits on `origin/ooo` (`40d38c6`, `3329dbc`, `9b9a954`, `8908e49`) carry the author `t`, which only a force push could change. The hook runs the script of the main worktree (`ftq`), so the fix acts only once `ftq` has it.
- Decided (D-149): the four commits by `t` stay as they are; the fix of the probe is pushed now.
- Pushed `origin/ooo` from `8908e49` to `a4b624a` (the probe fix, D-149, and the logs); the old hook of the main worktree polluted once more as expected (a stray commit and the name `t`), both removed right after.
- Decided and done in two commits (D-150, D-151), keeping every cycle of the 19 programs identical on all six configurations (`RsdMatched`, `TageWidth3Alu3Slot`, and their `Oldest` and `OldestFirst` variants; the student's select and half age-matrix code untouched):
  - D-150 (`4f4396a`): under `violLate`, `Lsq` reduces the 17 LQ violation candidates to four group winners in MA, registers them into WB, and finishes the 4-to-1 age reduction in WB beside the combinational `restart` `LutRam` read; `Core` passes `pendingLd` directly to `replayQ.io.pendingNext` without `& ~allocClear` (an assert checks that no popped replay uop reads a register allocated in the previous cycle), and `Fetch.io.held` includes `outstanding =/= 0` from registers instead of `lineKeep` on `irqSeen`.
  - D-151 (`27ff5a6`): `IssueQueue` registers `issueIdx` so the ~250-bit uop `MultiWriteRam` is read in `IS` instead of `SC` (while the selected slot sits in `released` before entering `freeList` one cycle later), `Core` registers `isReplayU` directly from `replayQ.headUops` without `popFire`'s ~900-bit fan-out, and `rrU` / `exU` / `recU` are clock-enabled so Vivado maps them to `FDRE` flip-flops (+1,300 to +2,000 FFs) instead of `SRL16E` shift registers. Bidirectional assertions check `RegNext(wake)` against `issue.bits` and `isUop.robTag === isTag`.
- `scripts/verify-config.sh` passes every step on `RsdMatched` and `TageWidth3Alu3Slot` (`lint`, `act4` 101 of 101, `golden`, `random` 12 of 12, `rv32emu`, `cosim`, `unit`); Spike agrees on 17 of 17 programs on `RsdMatched`, `TageWidth3Alu3Slot`, and `TageWidth3Alu3SlotOldest`.
- Vivado spec flow after D-150 and D-151 (`m9-vivado.md`):
  - `RsdMatched` (10 ns): `14.057 ns` (`71.14 MHz`), 29,496 LUTs, CoreMark IPC x MHz **68.62 (102 % of RSD's 67.4)** — `RsdMatched` passes RSD; `RsdMatchedOldest` (10 ns): `13.579 ns` (**73.64 MHz**, faster than RSD's 72.7 MHz), **71.91 (107 %)**; `RsdMatchedOldestFirst` (10 ns): `16.157 ns` (`61.89 MHz`), 64.03 (95 %).
  - `TageWidth3Alu3Slot` (9 / 10 / 11 ns): `14.820 / 15.508 / 14.997 ns` (mean `15.11 ns`), 40,444 to 40,536 LUTs, **79.05 to 82.72 (117 to 123 % of RSD)**.
  - `TageWidth3Alu3SlotOldest` (9 / 10 / 11 ns): `15.798 / 15.080 / 15.224 ns`, 40,706 to 40,840 LUTs, **79.73 to 83.52 (mean 81.99, 118 to 124 % of RSD, highest throughput so far)**; its worst path in all three runs is now in the front end (`gh` / `icache` to `TAGE` / `icache`), no longer in the issue queue.
  - `TageWidth3Alu3SlotOldestFirst` (10 ns): `18.033 ns` (`55.45 MHz`, `-2.04 ns` from D-143 and `-4.15 ns` from D-141), **72.99 (108 % of RSD)** — every 3-wide configuration now beats RSD; only `OldestFirst` still has its worst path in the issue queue (`prf/ready` through the chained per-lane grants back to `prf/ready`).
- Pushed `origin/ooo` from `a4b624a` to `275bf86` (D-150, D-151, the six-configuration Vivado table, and the verification logs); cleaned the old hook's probe commit and local user config right after.
- Found the main work tree's repository set to `core.bare = true` after that push (its configuration was written at 19:30, right after it), so git refused to work in it; set it back to `false`. The main work tree (`ftq`) was then moved forward to `275bf86`, so it now has the fixed probe of D-149.
- Measured `Tage` (2-wide) on `275bf86`, which the six-configuration table left out: CoreMark IPC 1.1332 (1.0978 before D-147, +3.2 %); spec flow at 9 / 10 / 11 ns: `14.188 / 14.226 / 13.564 ns` (70.48 / 70.29 / 73.72 MHz), 30,977 to 31,061 LUTs, CoreMark IPC x MHz **79.65 to 83.54 (118 to 124 % of RSD)**. It is level with the 3-wide (79.05 to 82.72) with 9,400 fewer LUTs. Worst paths: `lsq/freshV` to `prf/ready` (9 and 11 ns) and the `dcache/tags_ld` block RAM to `prf/ready` (10 ns). All three goals of D-139 are now met on the spec's metric: `RsdMatched` 102 %, the 3-wide 117 to 123 %, `Tage` 118 to 124 %.
- Pushed `origin/ooo` from `275bf86` to `e85866e` (the `Tage` measurement and its log); no pollution by the hook this time (the main work tree now has the fixed probe).
- D-152: the numbers of the project now live in one file, `comparison/results/summary.md` (current spec-flow results, history against RSD, IPC of every program, area by module, branch rates, slowest paths, missing data); `AGENTS.md` asks both Cursor and Claude to update it in the same commit as any run that gives one of its numbers.
- Filled the gaps it listed (`summary.md`, `m9-vivado.md`):
  - New configurations `TageOldest` and `TageOldestFirst` (D-140's two selects on the 2-wide TAGE). `TageOldest`: CoreMark IPC 1.1602, spec flow at 9 / 10 / 11 ns `13.389 / 13.088 / 13.506 ns` (74.69 / 76.41 / 74.04 MHz, faster than RSD's 72.7 MHz), 31,826 to 31,849 LUTs, **85.90 to 88.65 (127 to 132 % of RSD, the highest so far)**; Spike agrees on 17 of 17 programs; `verify-config.sh` not run yet. `TageOldestFirst` (10 ns): IPC 1.2052 but `15.440 ns` (64.77 MHz), 78.06 (116 %); its worst path is `prf/ready` to `prf/ready`, as on the other `OldestFirst` configurations.
  - Suite throughput (15-program geometric mean x MHz at 10 ns): `TageOldest` 0.9735 x 76.41 = 74.39, **122 % of RSD's 60.85** (`Tage` 110 %, 3-wide Oldest 118 %).
  - Branch rates over 17 programs: gshare (`RsdMatched`) 87.63 %, `Tage` 90.68 %, `TageWidth3Alu3Slot` 90.36 %, `TageWidth3Alu3SlotOldest` 90.45 %, `TageOldest` 90.79 %. TAGE loses to gshare on aha-mont64 and nsichneu.
  - Area of `RsdMatched` after the block RAM moves (synthesis without flattening): core 30,343 to 27,957 LUTs (D$ 2,849 to 1,868; front end with predictor 3,534 to 2,505), 1.33 times RSD's 21,059. The PRF group and the LSQ hold 5,914 of the 6,898 LUTs of the gap.
- Tried and dropped (not committed; the patch is outside the repo): the load answer's wake (`prf.io.wake(nInt + 2)`) from a register, a cycle later, on `TageOldest`. The D$ tag compare through `lsq.io.loadResp.valid` to `prf/ready` was the worst path of `TageOldest` at 11 ns and of `Tage` at 9 ns. With the register, that path left the top 20 and CoreMark IPC rose to 1.1662 (+0.5 %; crc32 lost 6.5 %, slre gained 1.8 %), but Tmin got worse at all three targets: `13.498 / 13.863 / 13.690 ns` against `13.389 / 13.088 / 13.506 ns`, so throughput fell to 84.1 to 86.4 (from 85.9 to 88.7). The next paths are within about 0.4 ns of the old one: `prf/ready` to `isV` and to `prf/ready` (the issue loop), `violInfo` to `replayQ/headV`, `lsq/sqHead` to `wordRowR`, and `icache/lastA` to the fetch buffer and the BTB. Removing one load path does not move the 2-wide clock; the issue loop and this group of paths have to move together.
- Timing survey of `TageOldest` (the 3,000 worst endpoints of each spec-flow run, worst slack per path family): the issue loop `prf/ready` to `prf/ready` is the worst path at 9 ns (-4.39 ns) and 10 ns (-3.09 ns) and 0.4 ns behind the worst at 11 ns. The next families trail it by 0.0 to 0.3 ns: the load answer to `prf/ready` (-4.33 / -2.80 / -2.51), `icache/lastA` to the predictor RAMs, the I$ and fetch (-4.05 / -3.07 / -2.15), the ROB to `minstret` (27 levels, -4.02 / -2.79), the LSQ to fetch through the rename stall (-4.13 at 9 ns), and `violInfo` to the replay queue and the D$ miss handlers (-2.63 / -2.17). Cutting paths outside the issue queue alone can raise the 2-wide clock by at most about 0.4 ns, at 11 ns only.
- Tried and dropped (patches kept outside the repo): the I$ tags read in the cycle of the request at each of the three addresses the request chooses from, kept in registers and chosen after (cycle-exact on all 19 programs), together with `minstret` adding the last cycle's retires from a register. `TageOldest` got slower at all three targets (`14.092 / 13.673 / 13.665 ns` against `13.389 / 13.088 / 13.506 ns`) and 1,350 LUTs larger; the new worst path at 11 ns starts at the choice register and still goes through the tag compare to the BTB address: the three-way choice and the write bypass cost about what the tag read did (the compare ends at 6.05 ns instead of 6.38 ns).
- Timing survey of `TageWidth3Alu3SlotOldest` on the current tree (the spec flow repeats D-151's numbers exactly: `15.798 / 15.080 / 15.224 ns`): unlike the 2-wide, the front end's next-PC loop is the worst family at all three targets (-6.80 / -5.08 / -4.22 ns): the second line's I$ hit through its serial bits and the slot kills to the next address and the predictor's block RAMs (9 ns), and `gh` through the TAGE tagged tables to the next address and the I$ address (10 ns). Behind it: `exMispTag` to the LSQ and the replay queue (-6.12 at 9 ns), the issue loop (-5.79 / -4.67), and `irqSeen` or the SQ through dispatch to the ROB's write addresses (-4.51 / -4.19).
- Tried and dropped (patch kept outside the repo): the next fetch address worked out for each case of the two lines' I$ ways (9 cases) from every way's serial bits, the hits choosing at the end. Cycle-exact on all 19 programs, and the I$ family dropped from -6.80 to -5.69 ns at 9 ns, but the copies put nine adders and kill chains behind `predTakenRaw`, so the `gh` to TAGE to next-address family got worse (-7.14 ns at 9 ns), with 800 more LUTs: `16.140 / 16.149 / 16.398 ns`, slower at every target. Its new worst path also goes through the I$ range check of the next address into `req.ready` and `keep`.

### 2026-12-26: the 3-wide front end chooses the fetch slots after the I$ hits

- D-153 (`ce491a1`, decided late on 12-25 after the three dropped tries above): for the next fetch address, `Fetch` works out each slot's valid and serial bits for every case of the lines' I$ ways (from `LineMemPort.opts`, the serial bits of every way), and the hits choose among the cases just before the one kill chain; the predictor's path to the next address is not touched. The I$ also checks the range of each of the three addresses the request chooses from (`LineMemPort.early`) and chooses after, so the choice is not before the check that feeds `req.ready`.
- Cycle-exact: all 19 programs on `RsdMatched`, `TageOldest` and `TageWidth3Alu3SlotOldest`. `verify-config.sh` passes on `RsdMatched` and `TageWidth3Alu3SlotOldest` (`act4` 101 of 101); Spike agrees on 17 of 17 programs.
- `TageWidth3Alu3SlotOldest` at 9 / 10 / 11 ns: `14.865 / 14.893 / 14.682 ns` (67.27 / 67.15 / 68.11 MHz; from `15.798 / 15.080 / 15.224 ns`), 41,114 to 41,187 LUTs (+430), CoreMark IPC x MHz **84.57 to 85.78 (125 to 127 % of RSD, from 118 to 124 %)**. The mean Tmin fell by 0.55 ns, at the edge of the Vivado noise of D-146, but at all three targets. The worst paths are no longer all in the front end: the SQ through dispatch to `fetch/bufPc` (9 ns), `lsq/retryFirst` to `prf/ready` (10 ns), and the second line's tag compare to the BTB address (11 ns).
- Not measured yet: the spec flow of the other configurations after D-153 (their front end changed too; their cycles did not).
- Spec flow after D-153 of two more configurations (cycles unchanged): `RsdMatched` (10 ns) `13.634 ns` (**73.35 MHz**, faster than RSD's 72.7), 29,294 LUTs, **70.75 (105 % of RSD**, from 102 %). `TageOldest` (9 / 10 / 11 ns) `14.276 / 13.981 / 13.888 ns` (70.05 / 71.53 / 72.00 MHz), **81.27 to 83.53 (121 to 124 %**, from 127 to 132 % on D-152's tree). Its worst paths are outside the front end in both trees (`lsq/freshV` and `lsq/retryFirst` to `prf/ready`, `exMispTag` to the D$ miss handlers), and the mean Tmin moved by 0.62 ns, as much as one netlist moves over the three targets (D-146); so the drop is not shown to come from D-153, but it is the number of the current tree. The highest throughput is now `TageWidth3Alu3SlotOldest` (125 to 127 %).
- Pushed `origin/ooo` from `dee2c6a` to `0f6d254` (D-153 and the logs of the dropped tries); the hash chain checks before the push (384 commits), and `CsrFileSpec` and `ElaborateSpec` pass on the tip.

### 2026-12-26: is the `TageOldest` drop after D-153 noise?

- The worst paths of `TageOldest` are outside the front end before and after D-153 (the LSQ's load answer to `prf/ready`, the issue loop). The issue loop's logic did not change, but at 9 ns its route grew by 0.75 ns (logic levels 14 in both); the placer put the LSQ elsewhere (slice centroid (77, 15) before, (31, 27) after), so the LSQ to `prf/ready` path crosses X 12 to 88.
- Two more targets on both trees (9.5 and 10.5 ns), so five targets each:
  - before D-153 (`dee2c6a`'s netlist): `13.389 / 13.402 / 13.088 / 13.733 / 13.506 ns` (9 / 9.5 / 10 / 10.5 / 11), mean **13.42 ns**;
  - after: `14.276 / 13.776 / 13.981 / 13.593 / 13.888 ns`, mean **13.90 ns**.
  - The two sets overlap a little (13.59 after is faster than 13.73 before), but 22 of the 25 pairs are slower after; the mean is 0.48 ns slower (about 3.5 % of throughput). So for the 2-wide core D-153 is more likely a small loss than noise, and the loss is in placement, not in the paths D-153 changed. The worst path at 9.5 and 10.5 ns is the LSQ (or the D$ tags) to `prf/ready` in both trees.
- The first try of these runs started four Vivado runs at once; the kernel killed one for memory, and WSL had to be restarted. Two at a time from now on.
- D-154 (student's choice of option 1): `CoreConfig.fetchWayCases` keeps D-153's front end on the 3-wide configurations only (its `TageWidth3Alu3SlotOldest` netlist is the same as D-153's); the 2-wide ones take the slots from the chosen line again. `TageOldest` at 9 / 10 / 11 ns: `13.492 / 13.210 / 13.560 ns`, **85.99 / 87.83 / 85.56 (128 / 130 / 127 % of RSD)**, back to the numbers of D-152. `RsdMatched` (10 ns): `13.312 ns` (75.12 MHz), **72.46 (108 %)**. Cycles unchanged; `verify-config.sh` passes on both, Spike agrees on 17 of 17 programs.
- Pushed `origin/ooo` from `0f6d254` to `5aefab7` (D-154 and the noise check); the hash chain checks (387 commits), and `CsrFileSpec` and `ElaborateSpec` pass on the tip. This log line is pushed right after, so `ooo` and `ftq` stay the same for the student's IQ work.

### 2026-12-26: review of putting the ready bits in the issue-queue entries

- Looked at the current wakeup (`ooo` at `b6c90b1`) before any change. `IssueQueue` still reads `PRF.readyMask` every cycle (`readyVec`: two 64-to-1 muxes per entry). D-009 chose CAM tag compare, but the RTL that was built is the scoreboard form. The select and the half age matrix stay as the student wrote them (D-086).
- On `TageOldest` after D-154 (`~/t1-tidy/viv/m159/TageOldest`, spec flow): at 9 ns the worst path is `lsq/retryV` to `prf/ready` (`-4.492 ns`, data path 13.321 ns, 16 levels). The issue loop `prf/ready` to `prf/ready` is path 12 (`-4.290 ns`, data path **13.226 ns**, 15 levels, logic 2.646 ns, route 10.580 ns). Split of that path from the register Q: ready mux about 3.00 ns, select about 3.77 ns, then `Mux1H` of `prd`, `1 << prd` and the ready write about 5.94 ns. At 10 and 11 ns none of the 20 worst paths is the issue loop (10 ns: `icache/lastA` to the I$ RAM; 11 ns: `lsq/retryV` to `prf/ready`).
- The proposed CAM (ready bits in the entry, wake tags broadcast) matches the loop, with three corrections that have to be in the first version or the cycles change: (1) a divide never drives `prf.io.wake` (`Core` excludes `isDivOp`); its `ready` bit is set only by the PRF write, so the divide write must be a CAM port; (2) `readyMask` is the registered `ready`, so a uop that enters in the same cycle as `allocClear` of its source would sample the old mapping as ready unless enqueue also looks at this cycle's `allocClear`; (3) enqueue must also see this cycle's wake and write ports, which the proposal already said. `PRF.ready` stays for enqueue. The LSQ to `prf/ready` path stays as long as `ldResp` still sets `ready` for enqueue; CAM only adds a second endpoint in the IQ.
- No RTL change yet. Next: the student decides whether to start A with those three corrections.

### 2026-12-26: the student started writing the CAM

- D-155 is in progress on `ftq` at `2095357` (the PRF `readySet` ports of Claude). The student added `rdy1` and `rdy2` to `IqEntry` and made `readyVec` read those bits instead of `readyMask`. The select, the age matrix, `D-142` fields and the `readySet` / `allocClear` ports are unchanged.
- The student then wrote the CAM in `IssueQueue`: live entries set `rdy1` / `rdy2` when any `readySet` port matches `prs1` / `prs2`; `enq` samples `!wait`, or `readyMask` without this cycle's `allocClear`, or this cycle's `readySet`. The select and the age matrix are still untouched.
- `sbt "testOnly ooo.exec.IssueQueueSpec"` on that tree: compiled, **0 of 9** passed. The directed tests still wake a live entry by poking `readyMask` (the waiting uop does not issue). The random tests poke a new `readyMask` every cycle, including clearing bits; the CAM never clears a ready bit, and the test never drives `readySet`. Next: `IssueQueueSpec` wakes through `readySet`, and the random mask only sets bits.

### 2026-12-26: the CAM works; the late load sets `prf.ready` a cycle later

- The student's CAM (D-155, `4f67579`): cycles identical to before on all 19 programs on `TageOldest` and `RsdMatched`, no assertion. `IssueQueueSpec` now wakes through `readySet`; its random test models the PRF ready bits (cleared through `allocClear`, set through `readySet`, seen by the entries a cycle before `readyMask`). The first version of that model failed on `rsdInterleaved`: a ready load sat behind other loads on its lane until its ROB tag was too old and the flush took it. Now nothing enters while the tags are old, as the old test made every source ready. 9 of 9 pass.
- D-156 (`95e0773`): the load response wakes the IQ entries in its cycle (one more `readySet` port of the IQ) and sets `prf.ready` one cycle later; the PRF's `readySet` carries it in that cycle for `enq`. Cycles identical again on both configurations; unit tests 20 of 20.
- `TageOldest` at 9 / 10 / 11 ns: `13.682 / 13.294 / 13.432 ns` (73.09 / 75.22 / 74.45 MHz), 31,876 to 31,912 LUTs (about 250 fewer), **84.80 / 87.27 / 86.38 (126 / 129 / 128 % of RSD)**, from `13.492 / 13.210 / 13.560 ns` after D-154. The mean Tmin moved from 13.42 to 13.47 ns, inside the noise of D-146: **no gain in frequency**.
- What did change: the issue loop is not among the 3,000 worst paths at any target (before, `prf/ready` to `prf/ready` was path 12 at 9 ns with 13.23 ns). The worst paths now are a wall of unrelated families within about 0.5 ns: `lsq/retryFirst` to the entries' `rdy1` (9 ns, 15 levels), the replay queue to `isV` and to the load wake register, `icache/lastA` to the TAGE base table, the D$ to the LSQ, the ROB to the CSRs. Raising the clock now needs several of these cut, not one.
- Checks of the tree with the CAM and D-156 (`827fe1c`), before the push: `scripts/verify-config.sh` passes every step on `TageOldest` and `RsdMatched` (lint, `act4` 101 of 101, golden, random, rv32emu, co-simulation, unit tests); Spike agrees on 17 of 17 programs on both.
- Pushed `origin/ooo` from `b6c90b1` to `20257df` (the review log, D-155 with the student's CAM, D-156, the timing and the checks); the hash chain checks (394 commits), and `CsrFileSpec` and `ElaborateSpec` pass on the tip. This log line is pushed right after, so `ooo` and `ftq` stay the same.
