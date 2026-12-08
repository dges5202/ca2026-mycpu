# Experiment BPW-2 — PHT update read-modify-write

- Decision: [D-032](../../decision.md) / [D-039](../../decision.md)
- Patch: [`../rsd-patches/experiments/BPW-2-pht-rmw.patch`](../rsd-patches/experiments/BPW-2-pht-rmw.patch)
- Idea: Replace fetch-time `phtPrevValue ± 1` writes with a **live counter re-read**
  at update time (true RMW), plus same-cycle write forwarding when two execute ports
  hit the same PHT entry.
- Implementation note: swap PHT body to `RegisterMultiPortRAM` (async multiport) with
  extra update read ports; keep a 1-cycle registered view for **prediction** so fetch
  timing matches the original `BlockMultiBankRAM`. Verilator IPC probe only — FPGA
  would map differently (not a drop-in BRAM).
- Raw: `comparison/raw/rsd-bpw2-pht-rmw/`
- Smoke: Fibonacci + PerformanceCounter **OK**

## Headline scores

| Suite | Default | BPW-2 | Δ |
|-------|---------|-------|---|
| CoreMark/MHz | 3.060285 | **3.082443** | **+0.72%** |
| Dhrystone DMIPS/MHz | 2.485103 | 2.477062 | −0.32% |

## Counters (whole-sim)

| Suite | Metric | Default | BPW-2 | Δ |
|-------|--------|---------|-------|---|
| CoreMark | IPC | 0.842916 | 0.845998 | +0.4% |
| CoreMark | br miss / MPKI | 7160 / 22.107 | 7014 / 21.656 | −2.0% miss |
| CoreMark | br@decode / MPKI | 4495 / 13.879 | 4547 / 14.039 | slightly worse |
| Dhrystone | IPC | 1.361618 | 1.358658 | −0.2% |
| Dhrystone | br miss / MPKI | 2371 / 3.349 | 2368 / 3.344 | ~same |
| Dhrystone | br@decode / MPKI | 7101 / 10.029 | 7549 / 10.662 | worse |

## Interpretation

- Helps CoreMark modestly; Dhrystone ~flat/slightly down.
- Weaker than **BPW-6+7** and solo **BPW-1** on CoreMark; does not move Dhrystone.
- For MyCPU: nice-to-have after fetch-RAS / optional BPW-1; not a first-priority win.
  Prefer a BRAM-friendly delayed-RMW if porting (this probe used register RAM).

## Status

- Experiment closed; RSD reverted to freeze baseline.
- Patch kept for reproduction (apply on top of freeze only).
