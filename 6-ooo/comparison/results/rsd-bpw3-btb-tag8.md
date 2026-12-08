# Experiment BPW-3 — BTB tag 4→8 on RSD

- Decision: [D-032](../../decision.md) / [D-033](../../decision.md)
- Patch: [`../rsd-patches/experiments/BPW-3-btb-tag8.patch`](../rsd-patches/experiments/BPW-3-btb-tag8.patch)
- Change: `BTB_TAG_WIDTH` 4 → 8 in `FetchUnit/FetchUnitTypes.sv` (entry grows; Verilator OK)
- Control: freeze default ([`rsd-default-bp-baseline.md`](rsd-default-bp-baseline.md))
- Raw: `comparison/raw/rsd-bpw3-btb-tag8/`

## Result: **no measurable gain** on CoreMark / Dhrystone

| Suite | Metric | Default | BPW-3 tag8 | Δ |
|-------|--------|---------|------------|---|
| CoreMark | CoreMark/MHz (timed) | 3.060285 | 3.060285 | 0 |
| CoreMark | whole-sim IPC | 0.842916 | 0.842916 | 0 |
| CoreMark | br miss / MPKI | 7160 / 22.107 | 7160 / 22.107 | 0 |
| CoreMark | br@decode / MPKI | 4495 / 13.879 | 4495 / 13.879 | 0 |
| Dhrystone | DMIPS/MHz (timed) | 2.485103 | 2.485103 | 0 |
| Dhrystone | whole-sim IPC | 1.361618 | 1.361618 | 0 |
| Dhrystone | br miss / MPKI | 2371 / 3.349 | 2371 / 3.349 | 0 |
| Dhrystone | br@decode / MPKI | 7101 / 10.029 | 7101 / 10.029 | 0 |

Rebuild used the tag=8 sources (verified in tree before revert). Verilator logs are not
byte-identical to default (Kanata timing text differs) but the counter block matches exactly.

## Interpretation

- On these two suites, **partial-tag aliasing is not the dominant decode flush source**.
  Large `br@decode` counts are more consistent with RAS/jal target fixes and “BTB miss ⇒
  assume not-taken” behavior (BPW-4 / BPW-6 / BPW-7) than with 4-bit tag collisions.
- Widening the tag alone is a **low-priority MyCPU improvement** for CoreMark/Dhrystone-class
  code; keep it optional. Prefer next RSD probes: RAS restore (BPW-7) or fetch-time RAS (BPW-6),
  once recovery plumbing is sketched.

## Status

- Experiment closed; RSD tree reverted to `BTB_TAG_WIDTH = 4` (freeze baseline).
- Patch kept for reproduction.
