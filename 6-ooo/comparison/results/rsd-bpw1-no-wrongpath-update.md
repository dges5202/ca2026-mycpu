# Experiment BPW-1 — filter wrong-path PHT/BTB updates

- Decision: [D-037](../../decision.md)
- Patch: [`../rsd-patches/experiments/BPW-1-no-wrongpath-update.patch`](../rsd-patches/experiments/BPW-1-no-wrongpath-update.patch)
- Idea: When any execute mispredict is in the `brResult` bundle, only those mispredicted
  ops may update PHT/BTB; sticky-discard the pending update queues without applying them.
  (Approximation of “don’t train on wrong path”; not full commit-time update.)
- Raw: `comparison/raw/rsd-bpw1-no-wrongpath-update/`

## Result: **CoreMark up, Dhrystone ~flat**

| Suite | Default | BPW-1 | Δ |
|-------|---------|-------|---|
| CoreMark/MHz | 3.060285 | **3.094251** | **+1.11%** |
| Dhrystone DMIPS/MHz | 2.485103 | 2.476102 | −0.36% |
| CoreMark br MPKI | 22.107 | 21.471 | better |
| Dhrystone br MPKI | 3.349 | 3.374 | ~same |

## Interpretation

Helps CoreMark about as much as RAS restore alone, without Dhrystone’s BPW-7 cliff.
Still short of **BPW-6+7** on Dhrystone. Useful as a cheap second knob after fetch-RAS;
not a substitute for it.

## Status

Reverted; patch kept.
