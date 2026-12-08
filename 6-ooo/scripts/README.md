# Scripts

Automation for elaborate/sim, IPC extraction, partition checks, result tables.  
Keep CLI documented in this file.

| Script | Purpose |
|--------|---------|
| `ooo-env.sh` | Source toolchain / RSD env |
| `check-env.sh` | Smoke-check tools |
| `rsd-extract-counters.py` | Parse `TestMain` counters (+ optional MPKI) from verilator/make logs |
| `rsd-run-benches.sh <label>` | Run CoreMark + Dhrystone benches; save under `comparison/raw/<label>/` |
| `rsd-run-coremark-iters.sh <label> <N>` | CoreMark with `ITERATIONS=N` (score from RSD mcycle line) |
| `vivado-smoke.tcl` / `install-vivado-host-deps.sh` | Vivado install helpers (D-006) |
