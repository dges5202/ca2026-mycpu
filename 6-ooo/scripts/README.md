# Scripts

Automation for elaborate/sim, IPC extraction, partition checks, result tables.  
Keep CLI documented in this file.

| Script | Purpose |
|--------|---------|
| `ooo-env.sh` | Source toolchain / RSD env |
| `check-env.sh` | Smoke-check tools |
| `build-bench-sim.sh [out]` | Build the C++ benchmark harness (`sim/bench_main.cpp`) around the current `CoreSystem` (D-102); `CONFIG=Tage` picks a named configuration |
| `run-bench-sim.py [-j N] ELF ...` | Run ELFs on it in parallel; one CSV row each, consoles under `build/bench-sim/logs/` |
| `draw-arch.py` | Draw `docs/img/arch-current.svg` and `arch-m7.svg` (`docs/01-architecture.md`) |
| `spike-compare.py PROGRAM.elf ...` | Compare every commit of whole benchmark programs with Spike |
| `pc-stream-compare.py --rsd-root DIR MY.elf RSD.elf ...` | Check that both cores commit the same instructions in the timed region |
| `rsd-extract-counters.py` | Parse `TestMain` counters (+ optional MPKI) from verilator/make logs |
| `rsd-run-benches.sh <label>` | Run CoreMark + Dhrystone benches; save under `comparison/raw/<label>/` |
| `rsd-run-coremark-iters.sh <label> <N>` | CoreMark with `ITERATIONS=N` (score from RSD mcycle line) |
| `vivado-smoke.tcl` / `install-vivado-host-deps.sh` | Vivado install helpers (D-006) |
