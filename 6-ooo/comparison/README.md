# Comparison vs RSD

Harness notes: [`../docs/04-comparison.md`](../docs/04-comparison.md).

Suggested subdirs:

- `results/` — IPC / counter tables (commit these)
- `raw/` — bulky logs (gitignored)
- `kanata/` — small sample traces

Current tables:

- RSD default benches: [`results/rsd-default-2026-12-08.md`](results/rsd-default-2026-12-08.md)
- RSD default BP/cache MPKI: [`results/rsd-default-bp-baseline.md`](results/rsd-default-bp-baseline.md)
- Experiment BPW-3 (BTB tag8): [`results/rsd-bpw3-btb-tag8.md`](results/rsd-bpw3-btb-tag8.md) — no gain
- Experiment BPW-7 (RAS restore): [`results/rsd-bpw7-ras-restore.md`](results/rsd-bpw7-ras-restore.md) — CoreMark↑ Dhrystone↓
- Experiment BPW-6+7 (fetch RAS + restore): [`results/rsd-bpw6-7-fetch-ras.md`](results/rsd-bpw6-7-fetch-ras.md) — **both suites up**
- Experiment BPW-1 / BPW-4: see leaderboard
- **Leaderboard:** [`results/rsd-bp-experiments-leaderboard.md`](results/rsd-bp-experiments-leaderboard.md)
- Experiment patches: [`rsd-patches/experiments/`](rsd-patches/experiments/)
