# Experiment BPW-4 — BTB allocate on not-taken conditionals

- Decision: [D-036](../../decision.md)
- Patch: [`../rsd-patches/experiments/BPW-4-btb-alloc-not-taken.patch`](../rsd-patches/experiments/BPW-4-btb-alloc-not-taken.patch)
- Idea: RSD only writes BTB on Taken. Also allocate when a conditional falls through,
  storing the **taken-target**, so a later fetch can `btbHit` and consult PHT.
- Raw: `comparison/raw/rsd-bpw4-btb-alloc-nt/`

## Result: **regression**

| Suite | Default | BPW-4 | Δ |
|-------|---------|-------|---|
| CoreMark/MHz | 3.060285 | **2.917621** | **−4.66%** |
| Dhrystone DMIPS/MHz | 2.485103 | **2.472585** | **−0.50%** |
| CoreMark br MPKI | 22.107 | 26.337 | worse |
| CoreMark br@decode MPKI | 13.879 | 17.432 | worse |

## Interpretation

RSD PHT resets to **weakly taken**. Allocating a BTB entry for a not-taken branch makes the
next encounter `btbHit && phtWeakTaken` → false Taken predictions until the PHT learns.
Capacity pressure may also evict useful taken entries.

**Do not** enable allocate-on-not-taken alone on MyCPU without also changing PHT init /
update policy (e.g. allocate only after a Taken once, or init/train toward not-taken).

## Status

Reverted to freeze; patch kept.
