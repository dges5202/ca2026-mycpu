# OoO comparison harness (M6)

How MyCPU OoO and RSD are run for fair IPC. Fill gaps as the harness grows; do not claim
"beats RSD" until this document and the tables in `comparison/results/` agree with the
[spec Method](https://hackmd.io/@sysprog/HJUp6qVx7l).

## Cores

| Side | Tree | Config | How it runs |
|------|------|--------|-------------|
| MyCPU OoO | this repo | `CoreConfig.RsdMatched` | `CoreSystem` (64-bit main memory + I$/D$ + device port: UART / CLINT / SimCtrl). Programs load through `io.memInit` (D-094). |
| RSD | `third_party/rsd` @ `v1.2.0` + freeze patches | default, FP/Z* off, `FLUCTUATION_RANGE=1` ([D-042](../6-ooo/decision.md)) | Verilator; `scripts/rsd-run-benches.sh`, `scripts/rsd-run-embench.sh` |

Memory timing both sides: 64-bit entries; RSD process latency (busy 2, read data 7 after accept); miss cost measured in [`docs/02-rsd-matched-params.md`](../6-ooo/docs/02-rsd-matched-params.md) (`icmiss` 11, `dcmiss` 21).

## Toolchain freeze

See [`results/toolchain.txt`](../results/toolchain.txt) and [D-005](../6-ooo/decision.md):

- GCC: Ubuntu `riscv64-unknown-elf-gcc` **13.2.0** + picolibc **1.8.6**
- Flags: `-march=rv32im_zicsr_zifencei -mabi=ilp32` + the suite's opt level
- Lab MyCPU's xPack 15.2 toolchain is **not** the comparison freeze (Lab builds only)

## Workloads

| Suite | MyCPU source / binary | RSD | Notes |
|-------|----------------------|-----|--------|
| Dhrystone | Lab MyCPU `software/benchmarks/dhrystone/dhrystone.c` (same file on both cores) | `scripts/rsd-run-mycpu-dhrystone.sh` (`bench/mycpu-dhrystone-rsd/`) | LOOPS=2000; MyCPU IPC **1.407** vs RSD **1.362** (+3.3%, within 5%) |
| CoreMark | `scripts/build-coremark-mycpu.sh` (`bench/coremark-mycpu/`, External rev `d5fad6bd`) | RSD `Verification/TestCode/Coremark` + [0002](../6-ooo/comparison/rsd-patches/0002-ca2026-bench-minstret.patch) | ITER=1, `-O3 -fno-builtin`; same source on both cores (D-097); MyCPU IPC **0.959** vs RSD **0.922** (+4.0%, within 5%) |
| Embench-IoT | `scripts/build-embench-mycpu.sh` (at RSD's code addresses, D-100) + the C++ harness (D-102) ([`bench/embench-mycpu/`](../6-ooo/bench/embench-mycpu/)) | `scripts/rsd-run-embench.sh` | Integer set; soft-float separate ([D-046](../6-ooo/decision.md)) |

## IPC protocol

1. Timed region marked in software (`perf:` lines from Lab runtime, or RSD `Fair IPC`).
2. IPC = Δ`minstret` / Δ`mcycle` (64-bit high/low/high on MyCPU; 32-bit unsigned wrap on RSD per D-043).
3. Same instruction stream in the timed region: checked on the commit PCs of both cores, all 15 programs equal ([`pc-stream.csv`](../6-ooo/comparison/results/pc-stream.csv)). The PCs come from the commit stages directly, not from Kanata files; MyCPU has no Kanata output yet.
4. M7 changes: the same binaries before and after, on 3 code layouts (CoreMark with `PAD` 0, 644, 1280, D-108; starting point in [`m7-baseline.csv`](../6-ooo/comparison/results/m7-baseline.csv)); CoreMark only until the best configuration is committed, then Dhrystone and Embench ([D-103, D-105](../6-ooo/decision.md)).

## How to run (MyCPU)

```bash
# Freeze ELFs (preferred by BenchRunSpec):
scripts/build-bench-sw.sh          # Dhrystone LOOPS=2000 + DureMark
scripts/build-coremark-mycpu.sh    # official CoreMark ITERATIONS=1
scripts/build-embench-mycpu.sh crc32 matmult-int aha-mont64

# IPC numbers: the C++ harness (D-102). Rebuild after any RTL change; a program then takes seconds to minutes.
scripts/build-bench-sim.sh
CONFIG=Tage scripts/build-bench-sim.sh build/bench-sim-tage   # another configuration
scripts/run-bench-sim.py -j 4 build/bench-sw/sw/mycpu/rv32im_zicsr/{coremark,dhrystone}.elf
# Embench at RSD's code addresses (D-100):
LDSCRIPT=bench/embench-mycpu/link-rsdlayout.ld OUT=$PWD/build/bench-sw/sw/mycpu/rv32im_zicsr-rsdlayout scripts/build-embench-mycpu.sh
scripts/run-bench-sim.py -j 4 build/bench-sw/sw/mycpu/rv32im_zicsr-rsdlayout/embench-*.elf

# Per-branch events of one program (X pc: EX mispredict, D pc: decode redirect, C cycle pc: commits in a window):
build/bench-sim/bench-sim <program.elf> +events=<file> [+commits=<from>:<to>]

# Cross-check on ChiselSim (about 15 times slower, same cycles):
sbt "testOnly ooo.BenchRunSpec"
EMBENCH_ONLY=crc32 sbt "testOnly ooo.EmbenchRunSpec"
# RSD same-source Dhrystone:
source scripts/ooo-env.sh && scripts/rsd-run-mycpu-dhrystone.sh 2000
```

On ChiselSim: one compiled `CoreSystem` model (D-095); each test resets and loads the ELF. Prefers
`build/bench-sw/...`, else Lab `build/sw/...`. Asserts `check: PASS` / checksum + `perf:` IPC.
Numbers go into [`comparison/results/ipc.csv`](../6-ooo/comparison/results/ipc.csv).

## Checking the instruction streams

```bash
# An RSD tree with the freeze patches and comparison/rsd-patches/experiments/EVENTTRACE-dump.patch, built with `make`
scripts/pc-stream-compare.py --rsd-root <RSD tree> <MyCPU ELF> <RSD ELF> ...
```

RSD ELFs: `comparison/raw/rsd-embench-mycpu-src/<bench>/code.elf`, `comparison/raw/rsd-coremark-mycpu-src/coremark-pad0/code.elf`.

## Whole programs against Spike

`scripts/spike-compare.py <ELF> ...` compares every commit (pc, instruction, rd value, store) of a benchmark with Spike, about 1.5 minutes for
CoreMark, Dhrystone, ud and crc32 together. It needs a `bench-sim` built after 2026-12-19 15:20 (`+full`).

## Still open

- Kanata output from MyCPU (samples are an M7 item).
