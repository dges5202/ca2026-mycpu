# Toolchain and test environment plan

What the project needs to build, test, compare and synthesize, and what this machine
(WSL Ubuntu-24.04) already has. Inventory taken 2026-12-08; re-check before each milestone.

Status legend: **have** (installed and used by Lab 3) · **get** (fetch/build, no admin decision) ·
**decide** (needs a choice from the student first).

## 1. Shared with Lab 3 (already installed)

Source the Lab 3 environment first in non-interactive shells: `source ~/t1-tidy/lab3-env.sh`
(sets `JAVA_HOME`, `VERILATOR_ROOT`, `RISCV`, `PATH`, and the lz4 shim for FST traces).

| Tool | Version here | Used for | Status |
|------|--------------|----------|--------|
| JDK | OpenJDK 17.0.21 (`~/.local/opt/jdk-17`) | sbt / Chisel | have |
| sbt | 1.13.1 (`project/build.properties` of Lab 3) | build | have |
| Scala | 2.13.18 | Chisel | have |
| Chisel | **7.16.0** (pin, same as Lab 3 `build.sbt` and the spec) | RTL | have (via sbt) |
| Verilator | 5.054 (`~/.local/opt/verilator`; Lab 3 needs ≥ 5.042) | ChiselSim, RTL sim, lint | have |
| RISC-V GCC (Lab 3) | xPack `riscv-none-elf-gcc` 15.2.0 (`~/riscv/toolchain`) | Lab 3 only; **not** the term-project comparison freeze | have |
| RISC-V GCC (comparison) | Ubuntu `riscv64-unknown-elf-gcc` **13.2.0** + `picolibc-riscv64-unknown-elf` **1.8.6** | MyCPU OoO + RSD software ([D-005](../decision.md)) | **have** (installed 2026-12-08) |
| rv32emu | v1.3 (`../ca2026-mycpu/externals/rv32emu/build/rv32emu`) | golden outputs, `jit` check, instruction counts | have |
| Sail RISC-V | prebuilt `sail_riscv_sim` (`../ca2026-mycpu/externals/sail-riscv`) | ACT4 reference | have |
| riscv-arch-test (ACT4) | pinned commit in `../ca2026-mycpu/tests/act4/VERSION` | ACT4, `mycpu-t3` expected count | have |
| mise + Ruby 3.4 + uv | `~/.local/bin/mise` | ACT4 UDB config generation | have (via mise) |
| riscv-tests | `../ca2026-mycpu/tests/riscv-tests` has `rv32um` | `rv32ui` / `rv32um` | **get**: locate the `rv32ui` source Lab 3 uses |
| Python | 3.15.2 | scripts, RSD config generator (needs ≥ 3.11) | have |
| GNU Make / CMake / host gcc | 4.4.1 / 3.28.3 / 13.3.0 | builds | have |
| lz4 headers | `/usr/include/lz4.h` + shim | Verilator FST traces | have |
| Waveform viewer | GTKWave, Surfer | debugging | have |
| Docker | 29.1.3 | not used for RSD ([D-003](../decision.md)) | have |

Machine: 16 cores, 30 GiB RAM, ~876 GiB free. Enough for parallel Verilator builds of both cores.

## 2. RSD v1.2.0 (comparison baseline)

Upstream `https://github.com/rsd-devel/rsd`, tag `v1.2.0` (commit 3ac575a). Clone command in
[`../third_party/README.md`](../third_party/README.md).

RSD's own environment (from its `.devcontainer/Dockerfile` and `Processor/Tools/SetEnv/SetEnv.sh`):

| Need | RSD default | Plan here |
|------|-------------|-----------|
| Verilator | v5.054 built from source | reuse ours (same version) |
| Python | 3.11+, stdlib only for config generation | have |
| RISC-V GCC | Ubuntu `gcc-riscv64-unknown-elf` + picolibc, `RSD_GCC_PREFIX=riscv64-unknown-elf-` | **decided ([D-005](../decision.md), supersedes D-002)**: same Ubuntu `riscv64-unknown-elf-gcc` 13.2.0 + picolibc for RSD and MyCPU comparison builds. `RSD_GCC_PATH=/usr/bin`, `RSD_GCC_PREFIX=riscv64-unknown-elf-`. |
| Build style | `./RunContainer.sh` dev container (Ubuntu 26.04 image), or manual setup with `MySetEnv.sh` | **decided ([D-003](../decision.md))**: manual setup in WSL with `Processor/Tools/SetEnv/MySetEnv.sh`; Docker not used. |
| Smoke test | `make -j$(nproc)` then `make test/level-1/run` → `Test Successful` | M0 exit item |
| Kanata | `make sim/kanata TEST_CODE=...` → `Processor/Src/Kanata.log` | M6 |
| Config | `Processor/Config/MicroArch.toml`; set `enable_fp_pipe`, `enable_zba`, `enable_zicond`, `enable_zicfilp` = false | M6 |
| Memory delay | `MemoryLatencySimulator.sv`, make fluctuation range 1 (fixed) | M6 |

RSD's container also installs clang/LLVM 22 (its ACT4), Zephyr and Buildroot tools; not needed for
this comparison.

## 3. Workloads (same sources for both cores)

| Workload | Pin | Notes | Status |
|----------|-----|-------|--------|
| CoreMark | RSD's pinned rev `d5fad6bd0948`, `Coremark` (RV32IM) variant | raise `ITERATIONS` and RSD `MaxTestInstructions` in `cfg.xml`; add `minstret` read; IPC only | get (via RSD's harness) |
| Dhrystone | one port for both | Lab 3 has `software/benchmarks/dhrystone`; check it can also run on RSD | decide which port |
| Embench-IoT | `embench-1.0`, `CPU_MHZ=1` | map `start_trigger` / `stop_trigger` to counter reads; soft-float benches reported apart; list exclusions | get |
| `jit` | Lab 3 `software/programs/jit` | exercises `fence.i` | have |

Per-core linker script + start-up code; timed code at the same address modulo 2 KiB (I$ way size).

## 4. Trace viewing and analysis

| Tool | Use | Status |
|------|-----|--------|
| Konata v1.2.0 | view Kanata logs of both cores | installed in `third_party/konata` (git-ignored). Since v1.0.0 it is a web page, the same zip for every system: `konata.sh` serves the traces in WSL and any browser opens them |
| Python scripts in `scripts/` | IPC tables, geo-mean, partition identity check | write when M6 starts |

## 5. Synthesis (M9)

| Tool | Need | Status |
|------|------|--------|
| Vivado (ML Standard, free edition covers `xc7z020`) | post-implementation LUT/FF/BRAM/timing for RSD default, MyCPU RSD-matched, best MyCPU | **installed & verified ([D-006](../decision.md), [D-069](../decision.md))**: Vivado ML **2024.2**, Vivado-only + Zynq-7000, `~/Xilinx/Vivado/2024.2` (batch Tcl + GUI verified; user-space `LOCPATH="$HOME/locale"`). Checklist: [`06-vivado-install.md`](06-vivado-install.md). |

Not needed until M9; host deps + env hooks are prepared so install can finish quickly once the `.bin` arrives.

## 6. Setup order

1. M0: clone RSD, run its level-1 test with our Verilator and the xPack GCC (D-002, D-003).
2. M1: create the sbt project with the Lab 3 pins (sbt 1.13.1, Scala 2.13.18, Chisel 7.16.0); one elaboration test; copy `sim/lint.vlt` from Lab 3.
3. M3: hook rv32emu / Sail co-sim and ACT4 to the new core.
4. M6: fetch CoreMark / Embench, fix memory timing, install Konata.
5. Before M8: finish Vivado 2024.2 install in WSL (D-006) once AMD clears the download.

## 7. Setup steps (for Cursor or by hand)

Each step: do it, run its check, and write the result into `PROGRESS.md`. If a step forces a choice
not covered by `decision.md`, stop and ask the student; record the answer as a new `D-NNN`.

### 7.1 RSD in WSL (M0)

1. Install comparison GCC (once): `sudo apt install gcc-riscv64-unknown-elf binutils-riscv64-unknown-elf picolibc-riscv64-unknown-elf` ([D-005](../decision.md)).
2. `source scripts/ooo-env.sh` (Lab 3 Verilator + RSD `MySetEnv`).
3. Clone: `cd third_party && git clone --branch v1.2.0 --depth 1 https://github.com/rsd-devel/rsd.git rsd`;
   check `git -C rsd rev-parse --short HEAD` starts with `3ac575a`.
4. `MySetEnv.sh`: `RSD_GCC_PATH=/usr/bin`, `RSD_GCC_PREFIX=riscv64-unknown-elf-`,
   `RSD_VERILATOR_BIN=$HOME/.local/opt/verilator/bin/verilator`.
5. From `third_party/rsd`: `make -j16`, then `make test/level-1/run`.
   Check: output contains `Test Successful (test/level-1/run)`.
6. `make sim/kanata TEST_CODE=Verification/TestCode/C/Fibonacci`; check `Processor/Src/Kanata.log` exists.
7. Keep smoke commands in [`../third_party/README.md`](../third_party/README.md).

### 7.2 Konata (M6)

1. Unpack `konata-v1.2.0.zip` of https://github.com/shioyadan/Konata/releases/tag/v1.2.0 in `third_party/konata`
   (sha256 `14f42cceef005224062d7de5fb4a228e056d3fb354b5e34695fd72e6599ae662`).
2. `bash third_party/konata/konata-v1.2.0/konata.sh <trace> [<second trace>]` and open the URL it prints. Done 2026-12-20 with the three samples in `comparison/kanata/`.

### 7.3 Vivado in WSL (before M8) — [D-006](../decision.md)

1. Version fixed: **2024.2**. Installer:
   `FPGAs_AdaptiveSoCs_Unified_2024.2_1113_1122_Lin64.bin` (AMD account; export clearance may be required).
2. Host deps (can run now): `scripts/install-vivado-host-deps.sh`.
3. Installed per [`06-vivado-install.md`](06-vivado-install.md)
   (Vivado only, Zynq-7000, `~/Xilinx`, [D-069](../decision.md)).
4. Check: `source scripts/ooo-env.sh` then `vivado -version` → 2024.2;
   `vivado -mode batch -source scripts/vivado-smoke.tcl`.
5. `RSD_VIVADO_ROOT` is set in `ooo-env.sh` to
   `$HOME/Xilinx/Vivado/2024.2`.
6. Env health: `scripts/check-env.sh` (Vivado line is WARN until installed).
