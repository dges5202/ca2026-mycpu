# Comparison vs RSD

Harness notes: [`../docs/04-comparison.md`](../docs/04-comparison.md).

Subdirectories:

- `results/` — IPC / counter tables (commit these)
- `raw/` — bulky logs (gitignored)
- `kanata/` — small sample traces for Konata v1.2.0: CoreMark (pad 0) on RSD, `RsdMatched` and `TageWidth4Alu4Slot`, each the 400 cycles from the first call of `matrix_test`.
  MyCPU: `PIPE_LOG=1 scripts/build-bench-sim.sh`, `scripts/kanata.py`. RSD: `VTestMain ... +RSD_LOG_FILE=RSD.log`, RSD's `KanataConverter.py`. Both: `scripts/kanata-cut.py`.
  Stage names: `scripts/kanata.py`; RSD also shows `Np` (next PC), and `Rw` is our `Wb`.

Tables and what each holds: [`results/README.md`](results/README.md).
Experiment patches: [`rsd-patches/experiments/`](rsd-patches/experiments/).
