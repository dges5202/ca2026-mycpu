# RSD freeze cycle accounting (first cut from event counters)

Source: existing Verilator freeze logs + `rsd-extract-counters.py`.
RSD only exports **event counts**, not stall-reason cycle tallies — this is an **estimate**.

## Penalty assumptions (for ranking only)

| Event | Assumed cycles / event |
|-------|-----------------------:|
| br_miss | 12 |
| br_miss_decode | 6 |
| ic_miss | 4 |
| d_load_miss | 4 |
| d_store_miss | 2 |
| mem_dep_miss | 8 |
| slf_fail | 8 |

**Caveat:** D-042 memory latency range = 1, so I$/D$ miss **cycle** cost in this sim is much smaller than realistic DRAM. Treat cache rows as event pressure, not absolute wall-time.

## Per-bench summary

### coremark-x10

- Whole-sim IPC: **0.948958**; cycles=3185336; commits=3022749
- Log: `comparison/raw/rsd-default-cm10-fixedlat/Coremark.verilator.log`

| Event | Count | MPKI | Est. cycles | Est. % of cycles |
|-------|------:|-----:|------------:|-----------------:|
| br_miss | 62592 | 20.71 | 751104 | 23.6% |
| br_miss_decode | 33515 | 11.09 | 201090 | 6.3% |
| ic_miss | 21187 | 7.01 | 84748 | 2.7% |
| d_load_miss | 155 | 0.05 | 620 | 0.0% |
| d_store_miss | 307 | 0.10 | 614 | 0.0% |
| mem_dep_miss | 14 | 0.00 | 112 | 0.0% |
| slf_fail | 0 | 0.00 | 0 | 0.0% |
| (residual / useful+other) | — | — | 2147048 | 67.4% |

Top estimated cycle sinks: br_miss (751104), br_miss_decode (201090), ic_miss (84748)

### dhrystone

- Whole-sim IPC: **1.380851**; cycles=512956; commits=708316
- Log: `comparison/raw/rsd-pad-noise-p0/Dhrystone.verilator.log`

| Event | Count | MPKI | Est. cycles | Est. % of cycles |
|-------|------:|-----:|------------:|-----------------:|
| br_miss | 2766 | 3.91 | 33192 | 6.5% |
| br_miss_decode | 5569 | 7.86 | 33414 | 6.5% |
| ic_miss | 777 | 1.10 | 3108 | 0.6% |
| d_load_miss | 120 | 0.17 | 480 | 0.1% |
| d_store_miss | 1380 | 1.95 | 2760 | 0.5% |
| mem_dep_miss | 0 | 0.00 | 0 | 0.0% |
| slf_fail | 0 | 0.00 | 0 | 0.0% |
| (residual / useful+other) | — | — | 440002 | 85.8% |

Top estimated cycle sinks: br_miss_decode (33414), br_miss (33192), ic_miss (3108)

### nsichneu

- Whole-sim IPC: **0.148662**; cycles=15066248; commits=2239785
- Log: `comparison/raw/rsd-embench-run/nsichneu/verilator.log`

| Event | Count | MPKI | Est. cycles | Est. % of cycles |
|-------|------:|-----:|------------:|-----------------:|
| br_miss | 59268 | 26.46 | 711216 | 4.7% |
| br_miss_decode | 81885 | 36.56 | 491310 | 3.3% |
| ic_miss | 1445573 | 645.41 | 5782292 | 38.4% |
| d_load_miss | 44 | 0.02 | 176 | 0.0% |
| d_store_miss | 43 | 0.02 | 86 | 0.0% |
| mem_dep_miss | 0 | 0.00 | 0 | 0.0% |
| slf_fail | 0 | 0.00 | 0 | 0.0% |
| (residual / useful+other) | — | — | 8081168 | 53.6% |

Top estimated cycle sinks: ic_miss (5782292), br_miss (711216), br_miss_decode (491310)

### slre

- Whole-sim IPC: **0.954787**; cycles=2572201; commits=2455903
- Log: `comparison/raw/rsd-embench-run/slre/verilator.log`

| Event | Count | MPKI | Est. cycles | Est. % of cycles |
|-------|------:|-----:|------------:|-----------------:|
| br_miss | 65148 | 26.53 | 781776 | 30.4% |
| br_miss_decode | 60739 | 24.73 | 364434 | 14.2% |
| ic_miss | 13618 | 5.55 | 54472 | 2.1% |
| d_load_miss | 77 | 0.03 | 308 | 0.0% |
| d_store_miss | 105 | 0.04 | 210 | 0.0% |
| mem_dep_miss | 7 | 0.00 | 56 | 0.0% |
| slf_fail | 0 | 0.00 | 0 | 0.0% |
| (residual / useful+other) | — | — | 1370945 | 53.3% |

Top estimated cycle sinks: br_miss (781776), br_miss_decode (364434), ic_miss (54472)

### picojpeg

- Whole-sim IPC: **1.118547**; cycles=3751689; commits=4196440
- Log: `comparison/raw/rsd-embench-run/picojpeg/verilator.log`

| Event | Count | MPKI | Est. cycles | Est. % of cycles |
|-------|------:|-----:|------------:|-----------------:|
| br_miss | 34458 | 8.21 | 413496 | 11.0% |
| br_miss_decode | 19970 | 4.76 | 119820 | 3.2% |
| ic_miss | 77634 | 18.50 | 310536 | 8.3% |
| d_load_miss | 330 | 0.08 | 1320 | 0.0% |
| d_store_miss | 566 | 0.13 | 1132 | 0.0% |
| mem_dep_miss | 16 | 0.00 | 128 | 0.0% |
| slf_fail | 0 | 0.00 | 0 | 0.0% |
| (residual / useful+other) | — | — | 2905257 | 77.4% |

Top estimated cycle sinks: br_miss (413496), ic_miss (310536), br_miss_decode (119820)

### edn

- Whole-sim IPC: **1.627745**; cycles=2139144; commits=3481980
- Log: `comparison/raw/rsd-embench-run/edn/verilator.log`

| Event | Count | MPKI | Est. cycles | Est. % of cycles |
|-------|------:|-----:|------------:|-----------------:|
| br_miss | 9656 | 2.77 | 115872 | 5.4% |
| br_miss_decode | 414 | 0.12 | 2484 | 0.1% |
| ic_miss | 588 | 0.17 | 2352 | 0.1% |
| d_load_miss | 597 | 0.17 | 2388 | 0.1% |
| d_store_miss | 617 | 0.18 | 1234 | 0.1% |
| mem_dep_miss | 5 | 0.00 | 40 | 0.0% |
| slf_fail | 0 | 0.00 | 0 | 0.0% |
| (residual / useful+other) | — | — | 2014774 | 94.2% |

Top estimated cycle sinks: br_miss (115872), br_miss_decode (2484), d_load_miss (2388)

### crc32

- Whole-sim IPC: **1.564512**; cycles=2571366; commits=4022934
- Log: `comparison/raw/rsd-embench-run/crc32/verilator.log`

| Event | Count | MPKI | Est. cycles | Est. % of cycles |
|-------|------:|-----:|------------:|-----------------:|
| br_miss | 201 | 0.05 | 2412 | 0.1% |
| br_miss_decode | 608 | 0.15 | 3648 | 0.1% |
| ic_miss | 184 | 0.05 | 736 | 0.0% |
| d_load_miss | 172 | 0.04 | 688 | 0.0% |
| d_store_miss | 40 | 0.01 | 80 | 0.0% |
| mem_dep_miss | 1 | 0.00 | 8 | 0.0% |
| slf_fail | 0 | 0.00 | 0 | 0.0% |
| (residual / useful+other) | — | — | 2563794 | 99.7% |

Top estimated cycle sinks: br_miss_decode (3648), br_miss (2412), ic_miss (736)

### huffbench

- Whole-sim IPC: **0.702319**; cycles=4094209; commits=2875440
- Log: `comparison/raw/rsd-embench-run/huffbench/verilator.log`

| Event | Count | MPKI | Est. cycles | Est. % of cycles |
|-------|------:|-----:|------------:|-----------------:|
| br_miss | 128648 | 44.74 | 1543776 | 37.7% |
| br_miss_decode | 44879 | 15.61 | 269274 | 6.6% |
| ic_miss | 1048 | 0.36 | 4192 | 0.1% |
| d_load_miss | 5922 | 2.06 | 23688 | 0.6% |
| d_store_miss | 16007 | 5.57 | 32014 | 0.8% |
| mem_dep_miss | 64 | 0.02 | 512 | 0.0% |
| slf_fail | 0 | 0.00 | 0 | 0.0% |
| (residual / useful+other) | — | — | 2220753 | 54.2% |

Top estimated cycle sinks: br_miss (1543776), br_miss_decode (269274), d_store_miss (32014)

## Cross-bench bottleneck ranking

| Bench | IPC | Dominant est. sink | I$ MPKI | br MPKI | D$ld MPKI |
|-------|----:|--------------------|--------:|--------:|----------:|
| coremark-x10 | 0.948958 | br_miss | 7.0 | 20.7 | 0.1 |
| dhrystone | 1.380851 | br_miss_decode | 1.1 | 3.9 | 0.2 |
| nsichneu | 0.148662 | ic_miss | 645.4 | 26.5 | 0.0 |
| slre | 0.954787 | br_miss | 5.5 | 26.5 | 0.0 |
| picojpeg | 1.118547 | br_miss | 18.5 | 8.2 | 0.1 |
| edn | 1.627745 | br_miss | 0.2 | 2.8 | 0.2 |
| crc32 | 1.564512 | br_miss_decode | 0.0 | 0.0 | 0.0 |
| huffbench | 0.702319 | br_miss | 0.4 | 44.7 | 2.1 |

## Takeaway for MyCPU

- **nsichneu**: if I$/frontend dominates, RAS alone will not lift its IPC 0.15 — need fetch/I$ story.
- **How RSD counts `ic_miss` (checked 2026-12-16, PROGRESS 2a).** `FetchStage.sv`: `icMiss = beginStall && pipeReg[0].valid && !icReadHit[0]`, summed in `PerformanceCounter.sv`. It counts once when a fetch stall begins with a missing slot 0, not once per retry cycle; wrong-path fetches count too (they cannot be told apart from this counter). For nsichneu the 645 MPKI is plausible: its `.text` is 22,233 bytes (`code.elf`), the I$ is 4 KiB (2 ways x 256 sets x 8-byte lines, `MicroArchConf.sv`), and the benchmark runs the whole function again and again, so straight-line code misses on every line, one per 2 instructions (500 MPKI), plus wrong-path misses. The 4-cycle penalty per miss used above is still an assumption.
- **Branch mispredict** remains material on CoreMark / Dhrystone / slre — keep fetch-RAS (pad-stable on slre) and a **correct** TAGE (D-047).
- Under latency=1, **do not** over-invest in cache for beating RSD until M6 uses a fairer memory model.
- Next refinement: instrument Controller stall reasons for true cycle split (ROB/IQ full, recovery bubbles).

