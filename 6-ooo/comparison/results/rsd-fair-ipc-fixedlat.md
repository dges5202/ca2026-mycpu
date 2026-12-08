# Fair IPC (Δminstret / Δmcycle) — fixed latency + minstrel ports

- Decision: [D-043](../../decision.md)
- Patches: freeze `0001` + [`0002-ca2026-bench-minstret.patch`](../rsd-patches/0002-ca2026-bench-minstret.patch)
- Protocol: read `mcycle` and `minstret` at start/stop of the timed region (32-bit, RSD);
  IPC = Δminstret / Δmcycle. Same binary on both configs.
- Raw: `comparison/raw/rsd-default-fixedlat-ipc/`, `rsd-bpw6-7-fixedlat-ipc/`

## Freeze baseline

| Suite | CoreMark/MHz or DMIPS/MHz | Fair IPC | Δinstret | Δmcycle |
|-------|---------------------------|----------|----------|---------|
| CoreMark (1 iter) | 3.164497 | **0.948966** | 299879 | 316006 |
| Dhrystone (2000) | 2.478453 | **1.432777** | 658046 | 459280 |

## BPW-6+7 spot-check (same ports)

| Suite | Score | Fair IPC | vs freeze IPC |
|-------|-------|----------|---------------|
| CoreMark | 3.167253 | **0.949793** | **+0.09%** |
| Dhrystone | 2.455999 | **1.419797** | **−0.91%** |

Instret counts match freeze exactly (same work); only cycles move.

## Notes

- Adding `csrr minstret` inside the timed region slightly changes absolute CoreMark/MHz vs
  the D-042 table (expected). Compare only configs that both have `0002` applied.
- Under this binary, BPW-6+7 is **near-flat on CoreMark IPC** and **slightly down on
  Dhrystone IPC**, unlike the D-042 mcycle-only ranking (+0.74% / +2.10%). Do **not**
  rewrite MyCPU priority until the full BPW suite is re-run under `0001+0002`.
- Spec’s 64-bit high/low/high read is still for MyCPU; RSD stays 32-bit here.
