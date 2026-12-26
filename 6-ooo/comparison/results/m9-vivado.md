# M9: area and timing on the xc7z020 (Vivado 2024.2)

Three designs ([D-119](../../decision.md) for the best configuration): RSD v1.2.0 as configured for the comparison (FP and Z* off, D-042),
`RsdMatched`, and `TageWidth3Alu3Slot`. All out of context on `xc7z020clg484-1`, synthesized, placed and routed, without the performance
counters (`SYNTH=1`; `RSD_DISABLE_PERFORMANCE_COUNTER`) and without the main memory, which is the test bench's model.

| | RSD | `RsdMatched` | `TageWidth3Alu3Slot` |
|---|---:|---:|---:|
| LUT (of 53,200) | 19,696 (37 %) | 33,711 (63 %) | 45,461 (85 %) |
| of which LUT RAM (of 17,400) | 4,757 | 6,471 | 9,938 |
| Flip-flops (of 106,400) | 10,898 | 12,104 | 14,525 |
| BRAM tiles (of 140) | 15.5 | 8 | 8 |
| DSP (of 220) | 4 | 4 | 4 |
| Clock target | 16 ns | 20 ns | 20 ns |
| Worst slack | +0.282 ns | -4.048 ns | -8.094 ns |
| Slowest path after routing | 15.7 ns | 24.0 ns | 28.1 ns |
| Fmax (target - slack) | 63.6 MHz | 41.6 MHz | 35.6 MHz |
| CoreMark IPC (three layouts, D-108) | 0.927 | 0.967 | 1.191 |
| IPC × Fmax (million instructions a second) | 59.0 | 40.2 | 42.4 |

- RSD met 20 ns (slack +1.884 ns, 55.2 MHz) and 16 ns. Vivado stops improving a path once the target is met, so 63.6 MHz is a lower bound for RSD.
  Ours miss 20 ns, so Vivado already worked on their paths.
- Slowest paths, about 80 % routing delay: RSD `recoveryManager` flush range to the dependence predictor; `RsdMatched` the store-queue head to the
  violation record (`violWb_pc`); `TageWidth3Alu3Slot` the ROB busy bits to the I$ replacement bits (`nru`).
- `TageWidth4Alu4Slot` (D-115) did not fit: 55,524 LUTs (104 %) after synthesis, 31.3 ns. That is why the best configuration is 3 wide (D-119).
- The IPC goal of the spec is met (CoreMark +28.5 %, Dhrystone +41.4 %, Embench geo-mean +20.2 % against RSD); in IPC × Fmax the best
  configuration is about 28 % behind RSD because of its clock.

## The flow of the spec (D-134)

The spec of 2026-12-22 fixes the cost step: a 10 ns target with default strategies (`synth.tcl`, `impl.tcl` as they are;
`rsd.tcl` for RSD), frequency 1 / (10 ns - WNS), throughput CoreMark IPC times frequency. These are the numbers of
[`results/synth.csv`](../../../results/synth.csv); the directive runs below are extra.

| | RSD | `RsdMatched` | `TageWidth3Alu3Slot` |
|---|---:|---:|---:|
| Slice LUTs | 20,425 | 34,283 | 45,124 |
| Flip-flops | 10,916 | 12,251 | 14,862 |
| Block RAM tiles | 15.5 | 8 | 8 |
| WNS at 10 ns | -3.754 ns | -11.122 ns | -11.784 ns |
| Frequency | 72.7 MHz | 47.3 MHz | 45.9 MHz |
| CoreMark IPC | 0.927 | 0.968 | 1.198 |
| Throughput (million instructions a second) | 67.4 | 45.8 | 55.0 (82 % of RSD) |

- Slowest paths, about 80 % routing delay: RSD the integer bypass to the D$ tag array write enable; both of ours an LSQ entry
  (store-queue committed bit, load-queue address) to the PRF ready bits.
- With the default strategies our clock is about 2 ns slower than with the timing directives (21.8 against 19.74 ns); RSD's
  about 0.75 ns slower (13.75 against 13.0 ns).

### Where the clock is lost against RSD (spec flow, every endpoint's worst path)

The worst path to every endpoint after routing, grouped by the function at each end (front end, rename, dispatch, issue queue
and replay, register read, execute and bypass, memory: LSQ and D$, ROB and recovery). Data path delay of the worst path in each
group; "> 12 ns" counts the endpoints whose worst path is longer than 12 ns.

| Group (from -> to) | RSD | `RsdMatched` | `TageWidth3Alu3Slot` | What it is in ours |
|---|---:|---:|---:|---|
| ROB -> issue queue, ROB, LSQ, rename, front end, PRF | 11.0 to 12.3 ns, 5 endpoints | 17.3 to 19.3 ns, 18,500 endpoints | 17.6 to 20.0 ns, 29,000 endpoints | a trap or refetch at the ROB head (head index, LUT RAM read, exception bit) flushes in the same cycle: the age compare in every entry of every queue |
| LSQ -> D$ | 13.4 ns (bypass to the tag array) | 19.6 ns, 9,400 endpoints | 20.6 ns, 10,300 endpoints | the committed store at the SQ head asks the D$, which decides LRU, MSHR and RAM writes in the same cycle |
| LSQ -> PRF ready, `pendingLd` | 13.2 ns | 20.9 ns | 21.6 ns | the load's answer (SQ search, D$ hit) decides the wakeup of its dependents |
| replay queue -> issue | 12.9 ns | 19.3 ns | 19.7 ns | the replay queue head chooses the ops of the IS stage |
| front end -> front end | 13.3 ns | 16.4 ns | 21.1 ns, 7,700 endpoints | RAS pointer to the stack; I$ `lastA` to the I$ address and the fetch PC (3 wide: worse) |

- RSD has one wall at 12 to 13.4 ns. Ours has five separate families at 17 to 21 ns, each with thousands of endpoints, so cutting
  one of them does not move the clock until the others are cut too. This is why single cuts gave little (D-122 to D-125, D-135).
- Per path, ours has about 23 logic levels against RSD's 16, and 0.73 ns of routing per level against 0.63 ns. With RSD's routing per
  level our worst path would be about 18.7 ns instead of 20.9 ns: about 2 ns comes from longer wires (85 % against 38 % of the
  LUTs), about 5 ns from the deeper logic in one cycle.
- The broadest family is the flush from the ROB head: RSD's recovery takes a cycle after commit detects a trap; ours flushes in the
  cycle the head is seen.

### After the flush is a cycle later (D-136, commit 0548167)

A trap or a fetch again at the ROB head, and an interrupt, start the flush a cycle after they are seen; the ROB is empty when its
pointers are equal; device requests go through a register. Every cycle of the 19 programs is the same on both configurations.

| Step | What changed | `RsdMatched` | Where the flush family started |
|---|---|---:|---|
| before | | 21.12 ns | the exception bit of the head entry |
| 1 | trap and fetch again a cycle later | 20.87 ns | the valid bit of the head entry (the interrupt check) |
| 2 | interrupt from the ROB count | 20.72 ns | the ROB tail (the count subtracts the pointers) |
| 3 | interrupt a cycle later, empty from equal pointers | 19.76 ns | the CSRs (the interrupt cause) |
| 4 | registered interrupt cause, registered device requests | 20.56 ns | the front end's empty register |

Steps 3 and 4 differ by less than the spread of place and route; the worst path moved to the LSQ. After step 4 the flush starts at a
register but still reaches about 12,000 endpoints at 17 to 18 ns (priority of 7 flush sources, the age compare in every entry,
80 % routing): its fan-out, not its depth. RSD's recovery reaches the issue queue in 2 levels (8.7 ns) because it is a state machine
over several cycles.

Remaining families after step 4 (RSD: none above 13.4 ns):

| Group | Worst | Endpoints > 12 ns |
|---|---:|---:|
| choose a load -> D$ -> wakeup (LSQ -> PRF, `pendingLd`) | 20.4 ns | about 200 |
| inside the LSQ | 19.4 ns | 9,414 |
| inside the front end (I$, RAS, BTB) | 18.9 ns | 1,821 |
| issue queue select -> wakeup | 18.4 ns | about 340 |
| flush broadcast (front end -> ROB, issue queue) | 18.0 ns | about 12,000 |
| issue queue -> execute, execute -> ROB | 17.5 ns | about 250 |

### Area against RSD by function (place and route, after step 4; D-137)

RSD's modules are pipeline stages; they are summed here by function. LUTs (logic and LUT RAM together).

| Function | RSD | `RsdMatched` | Difference | What differs |
|---|---:|---:|---:|---|
| ROB and recovery | 1,562 | 4,797 | +3,235 | ours: 6 status bits per entry (valid, busy, exception, refetch, misp, wrap) in flip-flops, written by rename, every execution unit, the flush and commit; a flush compares the age of all 64 entries. RSD's active list: one "finished" bit per entry in multi-port LUT RAM, valid from the head and tail pointers, a flush moves the tail only, one register for the oldest event |
| LSQ and memory pipeline | 2,736 | 5,506 | +2,770 | ours: about 70 bits per LQ entry with the MSHR wait state (a load that missed waits in the LQ, D-093); SQ data in flip-flops. RSD: an LQ entry is the address, mask and PC, a miss replays; SQ data in LUT RAM, read once after one store is chosen (forwarding from one store, not allowed by the spec) |
| D$ | 1,387 | 4,111 | +2,724 | ours: dirty (2 x 256) and LRU (256) bits in flip-flops, each read through a 256-way multiplexer; tags in LUT RAM with four read ports. RSD: tags and data in BRAM (21 RAMB18) |
| front end and rename | 3,170 | 5,042 | +1,872 | ours: predictor tables in LUT RAM (1,118); I$ tags in LUT RAM. RSD: in BRAM, the address a cycle earlier |
| PRF and ready bits | 2,883 | 4,443 | +1,560 | ours: ready, valid and zero bits per register in flip-flops, every write port compared with every register; write bypass in the read. RSD: one ready bit in LUT RAM, a separate bypass network |
| multiplier and divider | 603 | 1,874 | +1,271 | not the multiplier: of the 1,149 LUTs under `mul`, 723 are the two ALUs (the logic before the writeback data registers), 339 are the live value table of the PRF, 86 the ROB busy bits; the multiplier is about 130 LUTs and 4 DSPs (RSD: 47 LUTs and 3 DSPs) |
| issue queue, scheduler, replay | 3,736 | 4,362 | +626 | about the same |
| total | 20,425 | 32,951 | +12,526 | |

Vivado moves logic across module boundaries when it optimizes, so a module's count holds some logic of its neighbours: the
counts are a guide, checked by what a change saves (the multiplier row above was checked cell by cell). The out-of-order core
itself (issue queue and scheduling) is about the same size; the difference is in how state is stored around
it. Order of the next changes (D-137): the D$ dirty and LRU bits, the multiplier, the ROB status, all without changing cycles; then
measure before deciding on the LSQ.

### Loads start at the D$ from registers (D-138, commit 292568d)

The load that reads the D$ comes only from registers: the load that executed in the last cycle, or one chosen from the LQ in the last cycle (`loadFromReg`). A retried load is chosen from this cycle's store state, and a load that waits for a miss can be chosen a cycle before its line is ready, so it starts in the same cycle as before in most cases. Spec flow (10 ns, default strategies), single run each:

| | period | MHz | LUT | CoreMark IPC | IPC x MHz | of RSD (67.4) |
|---|---:|---:|---:|---:|---:|---:|
| `RsdMatched` | 17.13 ns | 58.4 | 30,205 | 0.9646 (was 0.9677) | 56.3 | 84 % |
| `Tage` | 17.23 ns | 58.0 | 32,609 | 1.0978 | 63.7 | 94 % |
| `TageWidth3Alu3Slot` | 20.36 ns | 49.1 | 41,692 | 1.1864 (was 1.1976) | 58.3 | 86 % |

Worst paths now: `TageWidth3Alu3Slot` the I$ last address to the line RAM address (20.36 ns). `RsdMatched`: SQ valid bits to the choice of the retried load (16.99 ns, 20 levels), ROB head to the oldest fault by age (16.58 ns, 19 levels), the load in MA through the store-forward check to `pendingLd` (16.70 ns, 18 levels), IQ to wakeup and PRF (16.4 to 16.8 ns), front end (16.0 ns).

### Cuts that keep every cycle, the evening of 12-22 (commits e2a9549, 0afac03, 5ee2556, fc02179)

The slot history takes earlier slots as valid (3-wide only), the oldest ROB fault by comparing every pair at once, the wait on older stores as a load by store matrix, and the ordering violation reported from MA. Every cycle is the same on all 19 programs. Spec flow, single run each:

| | period | MHz | LUT | CoreMark IPC | IPC x MHz | of RSD (67.4) |
|---|---:|---:|---:|---:|---:|---:|
| `RsdMatched` | 16.61 ns | 60.2 | 31,661 | 0.9646 | 58.1 | 86 % |
| `Tage` | 16.76 ns | 59.7 | 32,402 | 1.0978 | 65.5 | 97 % |
| `TageWidth3Alu3Slot` | 19.09 ns | 52.4 | 42,383 | 1.1864 | 62.2 | 92 % |

The 3-wide measured 18.64 ns (53.7 MHz) after the slot history change alone; the difference is within the run to run spread. Worst paths now: `RsdMatched` and `Tage` the replay queue head to the register ready bits (16.5 ns); `TageWidth3Alu3Slot` the fetch buffer address to the count of requests in flight (front end).

### The two oldest-first selects (D-140, D-141)

The issue queue chooses by a 16 x 16 age matrix in flip-flops instead of RSD's interleaved priority picker. `Oldest`: the oldest ready entry of each interleaved group; `OldestFirst`: the oldest ready entry of the class, then the oldest of the rest, one grant after the other. Same commit (c773e3d with the select), spec flow, single run each; the two rows with RSD's picker were run again with this commit and gave the same numbers as before (the picker's hardware is unchanged). IPC: CoreMark over the three layouts, Dhrystone, the geometric mean of the 15 Embench programs; all 19 programs pass their checks.

| | LUT | FF | period | MHz | CoreMark IPC | Dhrystone IPC | Embench geo-mean IPC | CoreMark IPC x MHz | of RSD (67.4) |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| `RsdMatched` | 29,374 | 11,753 | 15.13 ns | 66.1 | 0.9646 | 1.4002 | 0.8266 | 63.8 | 95 % |
| `RsdMatchedOldest` | 29,555 | 11,959 | 15.91 ns | 62.8 | 0.9764 | 1.4250 | 0.8442 | 61.4 | 91 % |
| `RsdMatchedOldestFirst` | 28,935 | 11,884 | 17.84 ns | 56.1 | 1.0342 | 1.4250 | 0.8537 | 58.0 | 86 % |
| `TageWidth3Alu3Slot` | 39,772 | 14,761 | 16.11 ns | 62.1 | 1.1864 | 1.9201 | 0.9423 | 73.6 | 109 % |
| `TageWidth3Alu3SlotOldest` | 41,506 | 14,912 | 17.08 ns | 58.5 | 1.2188 | 1.9737 | 0.9831 | 71.4 | 106 % |
| `TageWidth3Alu3SlotOldestFirst` | 42,058 | 14,972 | 22.18 ns | 45.1 | 1.2685 | 1.9789 | 0.9943 | 57.2 | 85 % |

- Cycles: `RsdMatchedOldest` fewer on 18 of the 19 programs (up to 6.4 %), the same on one; `RsdMatchedOldestFirst` fewer on 18 (up to 10.6 %); `TageWidth3Alu3SlotOldest` fewer on 18 (up to 13.2 %), more on one; `TageWidth3Alu3SlotOldestFirst` fewer on 17 (up to 14.7 %), more on one (+1.4 %).
- Worst paths: all four run through the select into the register ready bits or the issue stage valid bits (replay queue head or a PRF ready bit, through the choice, to the wakeup), 14 to 22 logic levels, 80 to 85 % routing. With RSD's picker the worst paths were the LQ to the replay queue (`RsdMatched`, 14.9 ns) and the replay queue head to the issue stage (`TageWidth3Alu3Slot`, 16.1 ns). `OldestFirst` chains the grants of a class (two int grants on the 2-wide, three on the 3-wide), which is the 22.2 ns of the 3-wide.
- Half the matrix (the student's change after the table above): only the 120 bits `age(r)(c)` with `r > c` are stored, the other half is read as the opposite. Every cycle count of the 19 programs is the same as with the full matrix, and the assert and the random test of the three policies pass on the 2-wide and the 3-wide. Spec flow, single run each; the changes in LUTs and in the clock are within the spread of place and route (up to 0.8 ns between runs), only the flip-flops move by more than that:

| | LUT | FF (full matrix) | period | MHz | CoreMark IPC x MHz | of RSD (67.4) |
|---|---:|---:|---:|---:|---:|---:|
| `RsdMatchedOldest` | 29,421 (29,555) | 11,885 (11,959) | 15.37 ns | 65.0 | 63.5 | 94 % |
| `RsdMatchedOldestFirst` | 30,061 (28,935) | 11,876 (11,884) | 17.33 ns | 57.7 | 59.7 | 89 % |
| `TageWidth3Alu3SlotOldest` | 41,856 (41,506) | 14,847 (14,912) | 16.44 ns | 60.8 | 74.1 | 110 % |
| `TageWidth3Alu3SlotOldestFirst` | 41,440 (42,058) | 14,839 (14,972) | 20.82 ns | 48.0 | 60.9 | 90 % |

  The flip-flops fall by 74, 8, 65 and 133 (about 120 are expected for the matrix; the rest is what Vivado does with the other logic). The slowest paths are the same families as before (a PRF ready bit or the replay queue to the ready bits and the issue stage; for `TageWidth3Alu3SlotOldest` the front end to an age matrix bit). With RSD's picker the throughput is 63.8 and 73.6, so `TageWidth3Alu3SlotOldest` (74.1) is level with it within the spread, and the other three are behind.
- The wake fields from the entries and the block at the output (D-142, D-143): the wakeup of the dependents took the destination register, the ROB tag and three flags from the uop RAM, after the choice and the read at an address with a fan-out of 270 to 344, and `issueBlock` of the replay queue stood at the start of the choice. Now `hasRd`, `prd` and `mdpWait` are in the entry (8 more flip-flops per entry), the wakeup and the kill check of the IS stage take their fields from the entries with the chosen entry (`IssueQueue.io.wake`; an assert compares them with the RAM), and `issueBlock` zeroes the grants and the valid bits after the choice. Every cycle of the 19 programs is the same on all six configurations. Spec flow, single run each (in brackets: before, with the half matrix for the oldest-first selects; the clock also after the first step alone):

| | LUT | FF | period | MHz | CoreMark IPC x MHz | of RSD (67.4) |
|---|---:|---:|---:|---:|---:|---:|
| `RsdMatched` | 28,531 (29,374) | 11,837 (11,753) | 14.65 ns (15.13; 14.83) | 68.3 | 65.9 (63.8) | 98 % |
| `TageWidth3Alu3Slot` | 40,653 (39,772) | 14,954 (14,761) | 15.39 ns (16.11; 16.46) | 65.0 | 77.1 (73.6) | 114 % |
| `RsdMatchedOldest` | 30,458 (29,421) | 11,981 (11,885) | 14.77 ns (15.37; 15.32) | 67.7 | 66.1 (63.5) | 98 % |
| `TageWidth3Alu3SlotOldest` | 42,204 (41,856) | 14,970 (14,847) | 16.72 ns (16.44; 16.95) | 59.8 | 72.9 (74.1) | 108 % |
| `RsdMatchedOldestFirst` | 30,608 (30,061) | 12,053 (11,876) | 17.06 ns (17.33; 16.39) | 58.6 | 60.6 (59.7) | 90 % |
| `TageWidth3Alu3SlotOldestFirst` | 42,477 (41,440) | 15,009 (14,839) | 20.07 ns (20.82; 20.85) | 49.8 | 63.2 (60.9) | 94 % |

  The two designs with RSD's picker gain the most (0.5 and 0.7 ns); `RsdMatchedOldest` gains 0.6 ns and is now level with `RsdMatched` in throughput (66.1 against 65.9), with 1.2 % more CoreMark IPC. `TageWidth3Alu3SlotOldest` is 0.3 ns slower, within the spread of place and route. The two `OldestFirst` rows gain 0.3 and 0.8 ns. The worst paths of the first four moved away from the select: the load queue to the violation record or the restart address (`RsdMatched`, `RsdMatchedOldest`), the store queue to the ROB RAM write enable (`TageWidth3Alu3Slot`). For the oldest-first selects they now end at the pipeline registers behind the uop RAM (the select, then the read at the chosen entry, 16.5 to 19.9 ns).
- On the spec's throughput with the full matrix none of the four was ahead of RSD's picker: the IPC gain (CoreMark +1.2 % and +7.2 % on the 2-wide, +2.7 % and +6.9 % on the 3-wide) is smaller than the clock lost.

## After the timing work (D-122 to D-125, D-130)

The table above is the first run, with the default flow. Since then every run uses the timing directives
(`opt_design -directive ExploreWithRemap`, `place_design -directive ExtraTimingOpt`, `phys_opt_design -directive AggressiveExplore`,
`route_design -directive AggressiveExplore`) at several targets, and RSD is pushed to a target it misses, so that its Fmax is no
longer a lower bound. Place and route varies by up to 0.8 ns between runs or targets; the best run is given.

| | RSD | `TageWidth3Alu3Slot` (committed) | `TageCrossLineSlot` (2 wide, D-130) |
|---|---:|---:|---:|
| Slice LUTs after place and route | | 45,121 (85 %) | 35,693 (67 %) |
| Best clock period | 13.0 ns | 19.74 ns | 18.67 ns |
| Fmax | 76.7 MHz | 50.7 MHz | 53.6 MHz |
| CoreMark IPC (three layouts) | 0.927 | 1.198 | 1.122 |
| IPC × Fmax | 71.1 | 60.7 (85 %) | 60.1 (85 %) |

- The changes since the first run keep every cycle (D-122, D-123 C): the I$ replacement bits a cycle later, the violation's pc read
  a cycle later and its flush check from registers, the D$ miss state a cycle ahead, the LSQ entries placed independently of dispatch.
- With the IPC ratios against RSD of the first run and the clock ratio 50.7 / 76.7, IPC × Fmax of `TageWidth3Alu3Slot` is about
  85 % of RSD's on CoreMark, 93 % on Dhrystone and 79 % on the Embench geo-mean.
- Tried and not kept, as they gave no better IPC × Fmax: a load pipeline one stage deeper (D-124: 7.5 % fewer instructions a cycle on
  CoreMark, 19.4 ns), a load that answers only on a D$ hit (D-125: 20.0 ns), the branch predictor not waiting for the I$ hit (D-129:
  0.3 % fewer instructions a cycle on CoreMark, 20.2 ns).
- The 2-wide configuration ties on CoreMark but loses on the others: 20.8 % more cycles on Dhrystone, 0.6 % to 18 % more on 14 of
  the 15 Embench programs. Its slowest path is the store queue to the PRF ready bits.

### Area against RSD, module by module (synthesis, D-130)

RSD's modules are grouped to match ours. Synthesis LUTs (logic and LUT RAM), out of context.

| Part | RSD modules | RSD | `RsdMatched` | Difference |
|---|---|---:|---:|---:|
| Load/store queue | `loadQueue`, `storeQueue`, `storeCommitter`, `loadStoreUnit`, `memoryDependencyPredictor` | 1,074 | 5,705 | +4,631 |
| Reorder buffer and recovery | `activeList`, `recoveryManager` | 1,507 | 4,665 | +3,158 |
| D$ | `dCache` | 1,414 | 4,013 | +2,599 |
| Multiplier and divider | `mulDivUnit` | 582 | 2,248 | +1,666 |
| PRF and bypass | `registerFile`, `bypassNetwork`, `bypassController` | 3,444 | 4,770 | +1,326 |
| Front end to rename | `ifStage` to `rnStage`, `brPred`, `btb`, `renameLogic*`, `rmt_wat` | 2,339 | 3,640 | +1,301 |
| I$ | `iCache` | 158 | 1,432 | +1,274 |
| Issue queue, wakeup, replay | `issueQueue`, `wakeupLogic`, `scheduler`, `wakeupPipelineRegister`, `destinationRAM`, `replayQueue` | 4,335 | 4,281 | -54 |
| Everything else (pipeline stages, ALUs, CSR, dispatch) | | 5,562 | 3,005 | -2,557 |
| Core | | 20,415 | 33,759 | +13,344 |

- The LSQ is the largest difference, and it is also where the slowest paths are now (load pick, store queue to the PRF ready bits).
  Why it is five times RSD's is not yet broken down.
- Ours places its pipeline registers and ALUs in `Core` itself, so "everything else" is smaller on our side.


### How large is the run to run spread? (D-146)

One synthesis per configuration (the netlist is the same for every target), then place and route at three target periods (9, 10, 11 ns), `4` threads, tip `c822fba`.
`Tmin` = target - WNS; throughput = CoreMark IPC (1.1864, 1.2188) x MHz.

| | target | WNS | Tmin | MHz | LUT | CoreMark IPC x MHz |
|---|---:|---:|---:|---:|---:|---:|
| `TageWidth3Alu3Slot` | 9 ns | -7.537 | 16.537 ns | 60.47 | 40,416 | 71.74 |
| | 10 ns | -6.824 | 16.824 ns | 59.44 | 40,414 | 70.52 |
| | 11 ns | -5.923 | 16.923 ns | 59.09 | 40,425 | 70.11 |
| `TageWidth3Alu3SlotOldest` | 9 ns | -7.287 | 16.287 ns | 61.40 | 41,857 | 74.83 |
| | 10 ns | -6.956 | 16.956 ns | 58.98 | 41,852 | 71.88 |
| | 11 ns | -5.552 | 16.552 ns | 60.42 | 41,757 | 73.63 |

- **Same netlist, three targets: `Tmin` varies by 0.39 ns (2.3 %) for the RSD picker and 0.67 ns (4.1 %) for `Oldest`.** The LUT count varies by under 0.3 %.
- The mean `Tmin` is 16.76 ns (picker) and 16.60 ns (`Oldest`): a difference of 0.16 ns, smaller than either spread. **So a clock difference below about 0.7 ns between two
  configurations cannot be read from one run.** `Oldest` has the higher throughput at each of the three targets (74.83, 71.88, 73.63 against 71.74, 70.52, 70.11), and its
  cycle gain (+2.7 % CoreMark IPC) is exact, but its clock is not shown to be better or worse than the picker's.
- Every one of the six runs is above RSD's 67.4 (70.11 to 74.83).
- This measures only the target period. A change of the netlist (a different commit of the same configuration) moved `TageWidth3Alu3Slot` between 16.11 and 20.36 ns in the
  runs above, so the real spread between commits is larger than this.

- **D-147 (rename does not wait for the return, in `Tage` and what is built on it):** `TageWidth3Alu3Slot` at 10 ns: 16.258 ns (61.5 MHz), 41,397 LUTs, 14,863 FFs, CoreMark
  IPC 1.2259, **75.4 (112 % of RSD)**. The clock is within the spread above; the LUTs are 983 more than the same target before (cause not analyzed). Worst path: the decode
  valid bit to the write enable of the IQ entries.

- **D-148 (the interrupt taken from a register; the IQ written without the flush decision):** `TageWidth3Alu3Slot` 15.718, 15.000, 15.489 ns at 9, 10, 11 ns
  (16.537 to 16.923 ns before D-147, so more than the spread), 40,429 to 40,482 LUTs, CoreMark IPC 1.2259, **77.99 to 81.73 (116 to 121 % of RSD)**. `RsdMatched` 14.821 ns
  at 10 ns, 29,222 LUTs, 65.08 (97 %). Worst paths now: the LQ's tags to the restart of a load on both, then the violation to the replay queue head and the global history
  to TAGE's table address.

- **D-150 and D-151 (split the LSQ `violLate` tournament tree across MA and WB, drop `& ~allocClear` from `replayQ.io.pendingNext` and `lineKeep` from `irqSeen`; read the IQ
  uop RAM in `IS` instead of `SC` and clock-enable `rrU`/`exU`/`recU` so Vivado uses `FDRE` instead of `SRL16E`):** every cycle of the 19 programs identical on all six
  configurations below (`27ff5a6`).

| | target | WNS | Tmin | MHz | LUT | FF | CoreMark IPC | IPC x MHz | of RSD (67.4) |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| `RsdMatched` | 10 ns | -4.057 | 14.057 ns | 71.14 | 29,496 | 13,136 | 0.9646 | **68.62** | **102 %** |
| `RsdMatchedOldest` | 10 ns | -3.579 | 13.579 ns | 73.64 | 30,353 | 13,235 | 0.9764 | **71.91** | **107 %** |
| `RsdMatchedOldestFirst` | 10 ns | -6.157 | 16.157 ns | 61.89 | 29,481 | 13,230 | 1.0345 | 64.03 | 95 % |
| `TageWidth3Alu3Slot` | 9 ns | -5.820 | 14.820 ns | 67.48 | 40,536 | 16,897 | 1.2259 | **82.72** | **123 %** |
| | 10 ns | -5.508 | 15.508 ns | 64.48 | 40,472 | 16,903 | 1.2259 | **79.05** | **117 %** |
| | 11 ns | -3.997 | 14.997 ns | 66.68 | 40,444 | 16,889 | 1.2259 | **81.74** | **121 %** |
| `TageWidth3Alu3SlotOldest` | 9 ns | -6.798 | 15.798 ns | 63.30 | 40,706 | 17,137 | 1.2595 | **79.73** | **118 %** |
| | 10 ns | -5.080 | 15.080 ns | 66.31 | 40,708 | 17,078 | 1.2595 | **83.52** | **124 %** |
| | 11 ns | -4.224 | 15.224 ns | 65.69 | 40,840 | 17,146 | 1.2595 | **82.73** | **123 %** |
| `TageWidth3Alu3SlotOldestFirst` | 10 ns | -8.033 | 18.033 ns | 55.45 | 42,152 | 17,071 | 1.3162 | **72.99** | **108 %** |

  - **`RsdMatched` passes RSD in throughput (`68.62` against `67.4`, `102 %`), and `RsdMatchedOldest` reaches `73.64 MHz` (above RSD's `72.7 MHz`) and `71.91` (`107 %`).**
  - **Every 3-wide configuration now beats RSD, including `TageWidth3Alu3SlotOldestFirst` (`18.033 ns`, `-2.04 ns` from D-143 and `-4.15 ns` from D-141, `72.99` = `108 %`).**
  - **`TageWidth3Alu3SlotOldest` has the highest throughput (`79.73` to `83.52`, mean `81.99` against `81.17` for RSD's picker, `118` to `124 %` of RSD)** and uses 1,000 fewer LUTs
    than before (`40,706` to `40,840`, only +250 to +350 over RSD's picker). Its worst path in all three runs is now in the front end (`gh` / `icache` to `TAGE` / `icache`), no
    longer in the issue queue.
  - Flip-flops rise by ~1,300 (2-wide) and ~2,000 (3-wide, 33 % of the Zynq-7020's 106,400 FFs) because `rrU` and `exU` are now `FDRE` flip-flops instead of `SRL16E` shift
    registers.
  - Worst paths now: `dcache/tags_ld` BRAM to `prf/ready` (`RsdMatched`), `violInfo` to `dcache/mshr` or `replayQ/headV` (`RsdMatchedOldest`, `TageWidth3Alu3Slot` at 10 ns),
    `gh` / `icache` to `TAGE` / `fetch` / `icache` (`TageWidth3Alu3Slot` at 9 and 11 ns, `TageWidth3Alu3SlotOldest` at 9, 10, 11 ns), and only on `OldestFirst` the chained
    per-lane wakeup (`prf/ready` through the serial lane grants back to `prf/ready`).

- **`Tage` (2-wide) after D-150 and D-151**, measured on `275bf86` at three targets, as the 3-wide above (it was not in the table above):

| | target | WNS | Tmin | MHz | LUT | FF | CoreMark IPC | IPC x MHz | of RSD (67.4) |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| `Tage` | 9 ns | -5.188 | 14.188 ns | 70.48 | 30,977 | 14,136 | 1.1332 | **79.87** | **119 %** |
| | 10 ns | -4.226 | 14.226 ns | 70.29 | 31,061 | 14,132 | 1.1332 | **79.65** | **118 %** |
| | 11 ns | -2.564 | 13.564 ns | 73.72 | 31,015 | 14,164 | 1.1332 | **83.54** | **124 %** |

  - CoreMark IPC rose from 1.0978 to 1.1332 (+3.2 %) since the last `Tage` measurement, from D-147 (rename no longer waits for the issue queue's return).
  - `Tage` is level with the 3-wide (`79.65` to `83.54` against `79.05` to `82.72`) with 9,400 fewer LUTs.
  - Worst paths: `lsq/freshV` to `prf/ready` at 9 and 11 ns, `dcache/tags_ld` BRAM to `prf/ready` at 10 ns.

### `TageOldest` and `TageOldestFirst` (D-152, 12-25)

The two oldest-first selects (D-140) on the 2-wide TAGE configuration. CoreMark IPC 1.1602 (`TageOldest`) and 1.2052 (`TageOldestFirst`); `TageOldest` matches Spike on 17 of 17 programs.

| Configuration | Target | Tmin | MHz | LUT | FF | Throughput | of RSD | Slowest path |
|---|---:|---:|---:|---:|---:|---:|---:|---|
| `TageOldest` | 9 ns | 13.389 ns | 74.69 | 31,849 | 14,260 | 86.65 | 129 % | `prf/ready` -> `prf/ready` |
| | 10 ns | 13.088 ns | 76.41 | 31,826 | 14,276 | 88.65 | 132 % | `prf/ready` -> `prf/ready` |
| | 11 ns | 13.506 ns | 74.04 | 31,847 | 14,251 | 85.90 | 127 % | `dcache/tags_ld` block RAM -> `prf/ready` |
| `TageOldestFirst` | 10 ns | 15.440 ns | 64.77 | 32,599 | 14,279 | 78.06 | 116 % | `prf/ready` -> `prf/ready` |

Block RAM: 23 tiles on `Tage` and `TageOldest`.

### `TageWidth3Alu3SlotOldest` after D-153 (12-25)

The fetch slots worked out for each case of the I$ ways and chosen by the hits, and the I$ range check made for each early address. Cycle-exact (CoreMark IPC 1.2595, all 19 programs).

| Target | Tmin | MHz | LUT | FF | Throughput | of RSD | Slowest path |
|---:|---:|---:|---:|---:|---:|---:|---|
| 9 ns | 14.865 ns | 67.27 | 41,133 | 17,083 | 84.73 | 126 % | `lsq/sq_14_valid` -> `fetch/bufPc` (CE) |
| 10 ns | 14.893 ns | 67.15 | 41,187 | 17,079 | 84.57 | 125 % | `lsq/retryFirst` -> `prf/ready` |
| 11 ns | 14.682 ns | 68.11 | 41,114 | 17,061 | 85.78 | 127 % | `icache/lastLA_1` -> `bp/tables/btb_data` address |

Before (D-151): `15.798 / 15.080 / 15.224 ns`, 79.73 to 83.52.

### `TageOldest` and `RsdMatched` after D-153 (12-26)

Cycles unchanged (19 programs).

| Configuration | Target | Tmin | MHz | LUT | FF | Throughput | of RSD | Slowest path |
|---|---:|---:|---:|---:|---:|---:|---:|---|
| `TageOldest` | 9 ns | 14.276 ns | 70.05 | 32,207 | 14,258 | 81.27 | 121 % | `lsq/freshV` -> `prf/ready` |
| | 10 ns | 13.981 ns | 71.53 | 32,228 | 14,267 | 82.99 | 123 % | `exMispTag` -> `dcache/mshr_0_stData` (CE) |
| | 11 ns | 13.888 ns | 72.00 | 32,160 | 14,261 | 83.53 | 124 % | `lsq/retryFirst` -> `prf/ready` |
| `RsdMatched` | 10 ns | 13.634 ns | 73.35 | 29,294 | 13,108 | 70.75 | 105 % | `exMispTag` -> `replayQ/headV` |

Before D-153: `TageOldest` `13.389 / 13.088 / 13.506 ns` (85.90 to 88.65), `RsdMatched` `14.057 ns` (68.62).

### `TageOldest` and `RsdMatched` after D-154 (12-26)

D-153's front end only on the 3-wide configurations. Cycles unchanged.

| Configuration | Target | Tmin | MHz | LUT | FF | Throughput | of RSD | Slowest path |
|---|---:|---:|---:|---:|---:|---:|---:|---|
| `TageOldest` | 9 ns | 13.492 ns | 74.12 | 32,167 | 14,268 | 85.99 | 128 % | `lsq/retryV` -> `prf/ready` |
| | 10 ns | 13.210 ns | 75.70 | 32,202 | 14,266 | 87.83 | 130 % | `icache/lastA` -> `icache/rams_0` address |
| | 11 ns | 13.560 ns | 73.75 | 32,117 | 14,276 | 85.56 | 127 % | `lsq/retryV` -> `prf/ready` |
| `RsdMatched` | 10 ns | 13.312 ns | 75.12 | 29,340 | 13,113 | 72.46 | 108 % | `lsq/sq_5_committed` -> `lsq/wordRowR` |

### `TageOldest` with ready bits in the IQ entries (D-155, D-156, 12-26)

The IQ entries keep a ready bit per source, set by tag (the student's CAM, D-155); a late load sets `prf.ready` a cycle after it wakes the entries (D-156). Cycles unchanged.

| Configuration | Target | Tmin | MHz | LUT | FF | Throughput | of RSD | Slowest path |
|---|---:|---:|---:|---:|---:|---:|---:|---|
| `TageOldest` | 9 ns | 13.682 ns | 73.09 | 31,895 | 14,293 | 84.80 | 126 % | `lsq/retryFirst` -> `iq/entries_11_rdy1` |
| | 10 ns | 13.294 ns | 75.22 | 31,912 | 14,277 | 87.27 | 129 % | `icache/lastA` -> TAGE base table address |
| | 11 ns | 13.432 ns | 74.45 | 31,876 | 14,266 | 86.38 | 128 % | `replayQ/uopV_9_0` -> `isV_2` |

The issue loop (`iq` to `iq`, before D-155 `prf/ready` to `prf/ready`) is not in the 3,000 worst paths at any of the three targets. Mean Tmin 13.47 ns, from 13.42 ns after D-154: within the noise of D-146.

## How to repeat

```sh
SYNTH=1 sbt "runMain ooo.soc.EmitCoreSystem <dir>/sv <config>"
cd <dir>/imp && vivado -mode batch -source synth/synth.tcl -tclargs ../sv 20 4 impl   # "impl": small stand-in main memory
vivado -mode batch -source synth/impl.tcl -tclargs 20 4                                 # in the same directory
# RSD: synth/rsd.tcl -tclargs third_party/rsd/Processor 16 4, then impl.tcl 16 4
```

Synthesis alone (black-box memory, `synth.tcl` without `impl`) gives 270 LUTs fewer: the stand-in is about 200 flip-flops and some XORs.
