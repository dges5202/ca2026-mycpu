# Comparison harness notes

Harness how-to: [`ooo-harness.md`](../../docs/ooo-harness.md). IPC table: [`../comparison/results/ipc.csv`](../comparison/results/ipc.csv); all tables: [`../comparison/results/README.md`](../comparison/results/README.md).

## Cores

| Core | Tree | Config |
|------|------|--------|
| RSD | `third_party/rsd` @ tag `v1.2.0` | default, FP off |
| MyCPU OoO | this directory | `RsdMatched`, then the sweep; best: `TageWidth3Alu3Slot` |

## Software freeze

| Item | Value |
|------|--------|
| GCC | Ubuntu `riscv64-unknown-elf-gcc` **13.2.0** + picolibc **1.8.6** ([D-005](../decision.md); not xPack) |
| Flags | `-march=rv32im_zicsr_zifencei -mabi=ilp32`; CoreMark and Embench `-O3 -fno-builtin` (`scripts/build-coremark-mycpu.sh`, `scripts/build-embench-mycpu.sh`); Dhrystone is Lab 3's `dhrystone.c`, `LOOPS=2000` |
| CoreMark rev | `d5fad6bd0948` (RV32IM variant) |
| Embench | `embench-1.0`, `CPU_MHZ=1` |
| Libgcc multilib | `rv32im/ilp32` |

## Memory timing freeze

| Item | Value |
|------|--------|
| Entry width | 64 bit |
| Busy / queueing | RSD's memory process on both cores: busy 2, read data 7 cycles after accept ([`ooo-harness.md`](../../docs/ooo-harness.md)) |
| Extra delay | fixed (RSD range=1) |
| Resulting miss latency (cycles) | I$ 11, D$ 21 (both cores; `icmiss` / `dcmiss` probes, see `docs/02`) |

## IPC protocol

1. Read `mcycle`/`minstret` as stable 64-bit (high, low, high)  
2. Boundaries **inside** timed region on both cores  
3. IPC = Δminstret / Δmcycle  

## Suites

| Suite | Notes |
|-------|--------|
| CoreMark | Raise ITERATIONS / MaxTestInstructions; report **IPC only** |
| Dhrystone | One port both cores |
| Embench | All that fit; soft-float FP benches separate; list exclusions |

## Result tables location

- Raw logs: `comparison/raw/` (gitignored if huge)  
- Summary markdown/CSV: `comparison/results/`  
- Kanata samples: `comparison/kanata/`  

## Attribution matrix

For each workload, IPC delta vs `RsdMatched`:

1. TAGE (same storage)  
2. Fetch across lines  
3. Width (fetch/rename/commit + stated issue classes)  
4. Window (ROB/IQ/LQ/SQ/PRF scaled together)  
5. Combination  
