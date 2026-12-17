# OoO comparison harness (M6)

How MyCPU OoO and RSD are run for fair IPC. Fill gaps as the harness grows; do not claim
"beats RSD" until this document and the tables in `comparison/results/` agree with the
[spec Method](https://hackmd.io/@sysprog/HJUp6qVx7l).

## Cores

| Side | Tree | Config | How it runs |
|------|------|--------|-------------|
| MyCPU OoO | this repo | `CoreConfig.RsdMatched` | `CoreSystem` (64-bit main memory + I$/D$ + device port: UART / CLINT / SimCtrl). Programs load through `io.memInit` (D-094). |
| RSD | `third_party/rsd` @ `v1.2.0` + freeze patches | default, FP/Z* off, `FLUCTUATION_RANGE=1` ([D-042](../decision.md)) | Verilator; `scripts/rsd-run-benches.sh`, `scripts/rsd-run-embench.sh` |

Memory timing both sides: 64-bit entries; RSD process latency (busy 2, read data 7 after accept); miss cost measured in [`docs/02-rsd-matched-params.md`](02-rsd-matched-params.md) (`icmiss` 11, `dcmiss` 21).

## Toolchain freeze

See [`results/toolchain.txt`](../results/toolchain.txt) and [D-005](../decision.md):

- GCC: Ubuntu `riscv64-unknown-elf-gcc` **13.2.0** + picolibc **1.8.6**
- Flags: `-march=rv32im_zicsr_zifencei -mabi=ilp32` + the suite's opt level
- Lab MyCPU's xPack 15.2 toolchain is **not** the comparison freeze (Lab builds only)

## Workloads

| Suite | MyCPU source / binary | RSD | Notes |
|-------|----------------------|-----|--------|
| Dhrystone | Lab MyCPU `software/benchmarks/dhrystone/dhrystone.c` (same file on both cores) | rebuild that file for RSD, or re-run after port | ≥ 100 000 retired instructions in the timed region; default Lab `LOOPS=500` is for RTL smoke — raise for M6 measure |
| CoreMark | Official CoreMark (rev in [`04-comparison.md`](04-comparison.md)); Lab `duremark` is a CoreMark-class interim for harness bring-up only | RSD `Verification/TestCode/Coremark` + [0002 minstret patch](../comparison/rsd-patches/0002-ca2026-bench-minstret.patch) | Report **IPC only** |
| Embench-IoT | port TBD; RSD already timed ([`bench/embench.md`](../bench/embench.md)) | `scripts/rsd-run-embench.sh` | Geo-mean of the integer set that fits |

## IPC protocol

1. Timed region marked in software (`perf:` lines from Lab runtime, or RSD `Fair IPC`).
2. IPC = Δ`minstret` / Δ`mcycle` (64-bit high/low/high on MyCPU; 32-bit unsigned wrap on RSD per D-043).
3. Same instruction stream in the timed region: Kanata commit PCs (still open).

## How to run (MyCPU)

```bash
# Freeze ELFs (preferred by BenchRunSpec):
make -C ../ca2026-mycpu/software PLATFORM=mycpu ARCH=rv32im_zicsr \
  LOOPS=2000 dhrystone duremark \
  RISCV=/usr CROSS=riscv64-unknown-elf- BUILD="$PWD/build/bench-sw"

sbt "testOnly ooo.BenchRunSpec"
```

One compiled `CoreSystem` model (D-095); each test resets and loads the ELF. Prefers
`build/bench-sw/...`, else Lab `build/sw/...`. Asserts `check: PASS` / checksum + `perf:` IPC.
Numbers go into [`comparison/results/ipc.csv`](../comparison/results/ipc.csv).

## Still open for M6 exit

- Port / link official CoreMark for MyCPU `link.ld` (DureMark is interim only).
- Same MyCPU `dhrystone.c` binary stream on RSD (RSD fair IPC today uses RSD's own Dhrystone).
- Kanata from MyCPU + PC-stream match.
- Timed-code pad to I$ way size (2 KiB).
- Embench on MyCPU; fill `ipc.csv` both columns; check ≤5% (D-085).
