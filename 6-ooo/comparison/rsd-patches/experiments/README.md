# RSD BP / microarch experiments (while waiting on Lab T4)

These patches are **not** part of the comparison freeze. They probe which
branch-prediction fixes are worth porting to MyCPU later ([D-028](../../../decision.md),
[D-032](../../../decision.md)).

## Rules

1. Keep [`../0001-ca2026-freeze.patch`](../0001-ca2026-freeze.patch) as the always-on baseline.
2. Apply **one** experiment patch at a time on top of freeze.
3. Re-run the same benches (`scripts/rsd-run-benches.sh <label>`).
4. Record default vs experiment in `comparison/results/`.
5. Revert the experiment before starting the next one (`git checkout -- <files>` in `third_party/rsd`).

## Current experiments

| ID | Patch | Idea | Status |
|----|-------|------|--------|
| BPW-3 | `BPW-3-btb-tag8.patch` | Widen BTB tag 4→8 | **done — no gain** ([results](../../results/rsd-bpw3-btb-tag8.md)) |
| BPW-4 | `BPW-4-btb-alloc-not-taken.patch` | BTB alloc on not-taken | **done — regress** CM −4.7% ([results](../../results/rsd-bpw4-btb-alloc-nt.md)) |
| BPW-1 | `BPW-1-no-wrongpath-update.patch` | Filter wrong-path PHT/BTB updates | **done — CM +1.1%**, Dhry ~flat ([results](../../results/rsd-bpw1-no-wrongpath-update.md)) |
| BPW-7 | `BPW-7-ras-restore.patch` | Full RAS snapshot restore | **done — mixed**: CM +0.8%, Dhry −4% ([results](../../results/rsd-bpw7-ras-restore.md)) |
| BPW-6+7 | `BPW-6-7-fetch-ras.patch` | Fetch-time RAS + restore | **done — both up**: CM +1.2%, Dhry +1.9% ([results](../../results/rsd-bpw6-7-fetch-ras.md)) |

Leaderboard: [`../../results/rsd-bp-experiments-leaderboard.md`](../../results/rsd-bp-experiments-leaderboard.md)

## Reproduce

```bash
source scripts/ooo-env.sh
cd third_party/rsd
# baseline already has freeze applied
git apply ../../comparison/rsd-patches/experiments/BPW-3-btb-tag8.patch
cd Processor/Src && make -j$(nproc)
cd ../../..
scripts/rsd-run-benches.sh rsd-bpw3-btb-tag8
# then revert:
cd third_party/rsd && git checkout -- Processor/Src/FetchUnit/FetchUnitTypes.sv
cd Processor/Src && make -j$(nproc)
```
