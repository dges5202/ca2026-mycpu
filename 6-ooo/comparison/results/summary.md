# Results summary

The current numbers of the project in one place (D-152). Every run that gives one of these numbers updates this file in the same commit, with the commit and date it was measured on; Claude copies it into the shared Claude Doc ("OoO MyCPU 期末專案：數據與表格整理", https://claude.ai/artifact/S4YA4NgAfPzNWroVeFPFSu). Rules: [`AGENTS.md`](../../AGENTS.md), section "Results summary".

## Method

- Spec flow (2026-12-22): Vivado 2024.2, `xc7z020clg484-1`, `synth/synth.tcl` and `synth/impl.tcl` with default strategies; frequency = 1 / (target - WNS); throughput = CoreMark IPC x MHz.
- RSD: 72.7 MHz x CoreMark IPC 0.927 = **67.4**, 20,425 LUTs, 15.5 block RAM tiles ([`m9-vivado.md`](m9-vivado.md), D-134).
- CoreMark IPC: mean of the three layouts pad0, pad644, pad1280 (D-108).
- One netlist varies by 0.39 to 0.67 ns in Tmin over 9 / 10 / 11 ns targets (D-146), so the 2-wide TAGE and 3-wide configurations are measured at all three targets.

## Current results (spec flow)

| Configuration | Target | Tmin | MHz | LUT | FF | CoreMark IPC | Throughput | of RSD | Commit, date |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| RSD | 10 ns | 13.754 ns | 72.7 | 20,425 | 10,916 | 0.927 | 67.4 | 100 % | v1.2.0 freeze |
| `RsdMatched` | 10 ns | 13.634 ns | 73.35 | 29,294 | 13,108 | 0.9646 | 70.75 | 105 % | ce491a1, 12-26 |
| `RsdMatchedOldest` | 10 ns | 13.579 ns | 73.64 | 30,353 | 13,235 | 0.9764 | 71.91 | 107 % | 27ff5a6, 12-25 |
| `RsdMatchedOldestFirst` | 10 ns | 16.157 ns | 61.89 | 29,481 | 13,230 | 1.0345 | 64.03 | 95 % | 27ff5a6, 12-25 |
| `Tage` | 9 ns | 14.188 ns | 70.48 | 30,977 | 14,136 | 1.1332 | 79.87 | 119 % | 275bf86, 12-25 |
| | 10 ns | 14.226 ns | 70.29 | 31,061 | 14,132 | 1.1332 | 79.65 | 118 % | 275bf86, 12-25 |
| | 11 ns | 13.564 ns | 73.72 | 31,015 | 14,164 | 1.1332 | 83.54 | 124 % | 275bf86, 12-25 |
| `TageOldest` | 9 ns | 14.276 ns | 70.05 | 32,207 | 14,258 | 1.1602 | 81.27 | 121 % | ce491a1, 12-26 |
| | 10 ns | 13.981 ns | 71.53 | 32,228 | 14,267 | 1.1602 | 82.99 | 123 % | ce491a1, 12-26 |
| | 11 ns | 13.888 ns | 72.00 | 32,160 | 14,261 | 1.1602 | 83.53 | 124 % | ce491a1, 12-26 |
| `TageOldestFirst` | 10 ns | 15.440 ns | 64.77 | 32,599 | 14,279 | 1.2052 | 78.06 | 116 % | D-152, 12-25 |
| `TageWidth3Alu3Slot` | 9 ns | 14.820 ns | 67.48 | 40,536 | 16,897 | 1.2259 | 82.72 | 123 % | 27ff5a6, 12-25 |
| | 10 ns | 15.508 ns | 64.48 | 40,472 | 16,903 | 1.2259 | 79.05 | 117 % | 27ff5a6, 12-25 |
| | 11 ns | 14.997 ns | 66.68 | 40,444 | 16,889 | 1.2259 | 81.74 | 121 % | 27ff5a6, 12-25 |
| `TageWidth3Alu3SlotOldest` | 9 ns | 14.865 ns | 67.27 | 41,133 | 17,083 | 1.2595 | 84.73 | 126 % | D-153, 12-25 |
| | 10 ns | 14.893 ns | 67.15 | 41,187 | 17,079 | 1.2595 | 84.57 | 125 % | D-153, 12-25 |
| | 11 ns | 14.682 ns | 68.11 | 41,114 | 17,061 | 1.2595 | 85.78 | 127 % | D-153, 12-25 |
| `TageWidth3Alu3SlotOldestFirst` | 10 ns | 18.033 ns | 55.45 | 42,152 | 17,071 | 1.3162 | 72.99 | 108 % | 27ff5a6, 12-25 |

Source: [`m9-vivado.md`](m9-vivado.md). RSD's Tmin is computed from 72.7 MHz. Block RAM: 23 tiles on `Tage` and `TageOldest` (of 140).

## History of throughput against RSD (spec flow, 10 ns)

Append a row for every new measurement of these three; the 3-wide and `Tage` use the 10 ns run.

| Step | Date | `RsdMatched` | `Tage` | `TageWidth3Alu3Slot` |
|---|---|---:|---:|---:|
| First spec-flow run (D-134) | 12-22 | 68 % | | 82 % |
| Loads from registers (D-138) | 12-22 | 84 % | 94 % | 86 % |
| Four cuts that keep every cycle | 12-22 | 86 % | 97 % | 92 % |
| Fetch and replay cuts | 12-23 | 90 % | 101 % | 90 % |
| SQ head address register | 12-23 | 93 % | 105 % | 99 % |
| Three more cuts | 12-23 | 96 % | 105 % | 104 % |
| SQ data in LUT RAM | 12-24 | 99 % | 110 % | 107 % |
| I$ replacement bits in LUT RAM | 12-24 | 98 % | 104 % | 106 % |
| Predictor tables and D$ tags in block RAM | 12-24 | 95 % | 110 % | 109 % |
| Wakeup fields from the entries (D-142, D-143) | 12-24 | 98 % | | 114 % |
| Interrupt from a register (D-148) | 12-25 | 97 % | | 121 % |
| LSQ violation split, IQ uop RAM in IS (D-150, D-151) | 12-25 | 102 % | 118 % | 117 % |
| Fetch slots for each I$ way case, early range check (D-153) | 12-26 | 105 % | | |

Source: the tables of [`m9-vivado.md`](m9-vivado.md) and the HackMD log of 12-22 to 12-25.

## IPC of every program

| Program | RSD | `RsdMatched` | `Tage` | `TageOldest` | `TageWidth3Alu3Slot` | `TageWidth3Alu3SlotOldest` |
|---|---:|---:|---:|---:|---:|---:|
| dhrystone | 1.3621 | 1.4002 | 1.5602 | 1.5856 | 1.9251 | 1.9812 |
| coremark-pad0 | 0.9217 | 0.9665 | 1.1320 | 1.1466 | 1.2404 | 1.2585 |
| aha-mont64 | 1.2087 | 1.2077 | 1.2294 | 1.2552 | 1.4558 | 1.4975 |
| crc32 | 1.5704 | 1.4328 | 1.4330 | 1.5310 | 1.4827 | 1.5316 |
| edn | 1.6232 | 1.6625 | 1.7349 | 1.7424 | 2.1332 | 2.2132 |
| huffbench | 0.6496 | 0.6782 | 0.7838 | 0.8272 | 0.8303 | 0.9258 |
| matmult-int | 1.2940 | 1.3032 | 1.3792 | 1.3512 | 1.5637 | 1.5935 |
| nettle-aes | 1.0360 | 1.0798 | 1.0869 | 1.1088 | 1.1547 | 1.1900 |
| nettle-sha256 | 0.3786 | 0.3793 | 0.3807 | 0.3821 | 0.3913 | 0.3962 |
| nsichneu | 0.1487 | 0.1488 | 0.1462 | 0.1462 | 0.1471 | 0.1471 |
| qrduino | 0.5869 | 0.6296 | 0.7485 | 0.7863 | 0.8367 | 0.8719 |
| sglib-combined | 0.4569 | 0.4920 | 0.6830 | 0.6989 | 0.7294 | 0.7624 |
| slre | 0.9288 | 1.1491 | 1.4575 | 1.4863 | 1.6387 | 1.6933 |
| statemate | 1.4664 | 1.5259 | 1.6872 | 1.7828 | 1.6922 | 1.9509 |
| ud | 1.0011 | 1.1145 | 1.0722 | 1.0883 | 1.1551 | 1.1504 |
| picojpeg | | 1.1825 | 1.2419 | 1.2678 | 1.3424 | 1.3898 |
| wikisort | | 0.5182 | 0.5188 | 0.5205 | 0.5346 | 0.5550 |
| **Geometric mean (15)** | **0.8370** | **0.8714** | **0.9517** | **0.9735** | **1.0420** | **1.0822** |
| Suite throughput (x MHz at 10 ns) | 60.85 | 61.99 | 66.90 | 74.39 | 67.19 | 71.76 |
| of RSD | 100 % | 102 % | 110 % | 122 % | 110 % | 118 % |

Sources: RSD from [`ipc.csv`](ipc.csv) (12-20; picojpeg and wikisort do not fit RSD's ROM and stay out of the mean, D-099); `RsdMatched` from the run of 12-24 (its cycles have not changed since); the others from `scripts/bench-run.sh` on 275bf86 and D-152 (12-25).

## Area by module (synthesis without flattening)

| Function | RSD | `RsdMatched` 12-24 (before the block RAM moves) | `RsdMatched` 12-25 (D-152) |
|---|---:|---:|---:|
| PRF, bypass, pipeline registers, core glue | 4,435 | 8,566 | 7,773 |
| LSQ | 2,173 | 4,767 | 4,749 |
| Front end, rename (with the I$) | 3,036 | 4,031 | 3,002 |
| D$ | 1,246 | 2,849 | 1,868 |
| ROB | 1,122 | 2,085 | 2,082 |
| IQ, scheduling, replay | 5,637 | 5,343 | 5,795 |
| ALU, multiply, divide | 2,020 | 1,974 | 1,974 |
| CSR, interrupts, IO | 1,348 | 954 | 940 |
| **Core** | **21,059** | **30,343** | **27,957** |

Source: `report_utilization -hierarchical` after synthesis without flattening, on RSD v1.2.0 and on `RsdMatched` (12-24: before f8c5ce2; 12-25: the tree of D-152). The core is now 1.33 times RSD's; the PRF group and the LSQ hold 5,914 of the 6,898 LUTs of the gap.

## Branch prediction

| Program | Conditional branches of instructions | gshare (`RsdMatched`) | `Tage` | `TageWidth3Alu3Slot` | `TageWidth3Alu3SlotOldest` | MPKI gshare | MPKI `Tage` | MPKI 3-wide |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| sglib-combined | 22.5 % | 69.34 % | 81.90 % | 81.72 % | 81.83 % | 68.89 | 40.67 | 41.07 |
| qrduino | 14.8 % | 69.44 % | 76.97 % | 77.36 % | 77.52 % | 45.16 | 34.05 | 33.47 |
| huffbench | 22.3 % | 80.71 % | 84.54 % | 84.64 % | 84.86 % | 42.99 | 34.45 | 34.23 |
| nsichneu | 34.4 % | 92.16 % | 91.68 % | 91.68 % | 91.68 % | 26.97 | 28.62 | 28.62 |
| coremark-pad0 | 17.8 % | 89.82 % | 94.08 % | 93.58 % | 93.77 % | 18.12 | 10.54 | 11.42 |
| aha-mont64 | 10.1 % | 83.47 % | 81.14 % | 80.46 % | 80.26 % | 16.74 | 19.10 | 19.79 |
| slre | 21.4 % | 92.91 % | 97.10 % | 95.83 % | 95.85 % | 15.13 | 6.20 | 8.91 |
| wikisort | 12.8 % | 93.39 % | 94.32 % | 94.02 % | 94.23 % | 8.49 | 7.29 | 7.68 |
| picojpeg | 9.5 % | 93.02 % | 94.98 % | 94.92 % | 94.96 % | 6.60 | 4.75 | 4.81 |
| matmult-int | 11.6 % | 95.24 % | 97.13 % | 96.12 % | 97.51 % | 5.50 | 3.31 | 4.48 |
| dhrystone | 15.6 % | 97.64 % | 99.99 % | 98.81 % | 98.81 % | 3.69 | 0.02 | 1.86 |
| statemate | 7.7 % | 95.31 % | 99.99 % | 96.87 % | 96.87 % | 3.62 | 0.01 | 2.42 |
| edn | 10.2 % | 97.28 % | 98.49 % | 98.53 % | 98.53 % | 2.77 | 1.53 | 1.50 |
| nettle-sha256 | 1.1 % | 90.10 % | 97.77 % | 97.72 % | 97.72 % | 1.07 | 0.24 | 0.25 |
| nettle-aes | 1.5 % | 95.41 % | 99.11 % | 99.33 % | 99.11 % | 0.69 | 0.13 | 0.10 |
| ud | 13.2 % | 99.94 % | 97.53 % | 99.94 % | 97.50 % | 0.07 | 3.27 | 0.08 |
| crc32 | 4.4 % | 99.90 % | 99.90 % | 99.90 % | 99.90 % | 0.04 | 0.04 | 0.04 |
| **All 17** | | **87.63 %** | **90.68 %** | **90.36 %** | **90.45 %** | | | |

Source: `misp_cond` of the events CSV (`RsdMatched` 12-24, the others 275bf86); the conditional branches counted from the commit stream between `bench_mark_start` and `bench_mark_stop`. MPKI counts conditional mispredictions only. TAGE's direction tables hold 4,096 bits, RSD's gshare budget.

The select policy changes the rates a little because it changes when branches resolve: over all 17 programs `TageOldest` predicts 90.79 % and `TageOldestFirst` 90.85 % (CoreMark pad0: 94.27 % and 95.20 %), from the D-152 runs.

## Slowest paths

| Configuration | Target | Slowest path (from -> to) |
|---|---|---|
| `RsdMatched` | 10 ns | `dcache/tags_ld` block RAM -> `prf/ready` |
| `RsdMatchedOldest` | 10 ns | `violInfo` -> `dcache/mshr` or `replayQ/headV` |
| `Tage` | 9, 11 ns | `lsq/freshV` -> `prf/ready` |
| `Tage` | 10 ns | `dcache/tags_ld` block RAM -> `prf/ready` |
| `TageOldest` | 9, 10 ns | `prf/ready` -> `prf/ready` |
| `TageOldest` | 11 ns | `dcache/tags_ld` block RAM -> `prf/ready` |
| `TageOldestFirst` | 10 ns | `prf/ready` -> `prf/ready` |
| `TageWidth3Alu3Slot` | 10 ns | `violInfo` -> `dcache/mshr` or `replayQ/headV` |
| `TageWidth3Alu3Slot` | 9, 11 ns | `gh` / `icache` -> TAGE / `fetch` / `icache` |
| `TageWidth3Alu3SlotOldest` | 9 ns | `lsq/sq_N_valid` -> dispatch -> `fetch/bufPc` (D-153) |
| `TageWidth3Alu3SlotOldest` | 10 ns | `lsq/retryFirst` -> `prf/ready` (D-153) |
| `TageWidth3Alu3SlotOldest` | 11 ns | second line `icache/lastLA` -> BTB address (D-153) |
| `TageWidth3Alu3SlotOldestFirst` | 10 ns | `prf/ready` -> serial lane grants -> `prf/ready` |

Source: `impl-paths.txt` of each spec-flow run, and [`m9-vivado.md`](m9-vivado.md).

## Missing data

- Spec flow after D-153 of `Tage`, `TageOldestFirst`, `RsdMatchedOldest`, `RsdMatchedOldestFirst`, `TageWidth3Alu3Slot` and `TageWidth3Alu3SlotOldestFirst` (their front end changed; their cycles did not). `TageOldest` was 129 to 132 % on D-152's tree and 121 to 124 % after D-153, with its worst paths outside the front end both times (`lsq/freshV` and `lsq/retryFirst` to `prf/ready`, `exMispTag` to the D$ miss handlers): a mean Tmin 0.62 ns longer, as large as the noise of one netlist over the three targets (D-146). At five targets (9 to 11 ns, step 0.5) the mean Tmin is 13.42 ns before D-153 and 13.90 ns after, 22 of 25 pairs slower: a small loss through placement is more likely than noise.

- Area by module of `Tage`, `TageOldest` and the 3-wide on the current tree (only `RsdMatched` was measured again).
- Block RAM tiles of `RsdMatched` and the 3-wide on the current tree.
- `TageOldest` passes Spike (17 of 17 programs) but has not run `scripts/verify-config.sh`.
