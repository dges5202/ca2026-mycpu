# Experiment BPW-6+7+1 stack — fetch RAS + restore + no wrong-path update

- Decision: [D-032](../../decision.md) / [D-038](../../decision.md)
- Patch: [`../rsd-patches/experiments/BPW-6-7-1-stack.patch`](../rsd-patches/experiments/BPW-6-7-1-stack.patch)
  (manual merge of BPW-6+7 then BPW-1; `git apply` of BPW-1 alone fails on `BTB.sv` after BPW-6)
- Idea: Stack the two best solo/pair wins and check additivity.
- Control: freeze default; compare also to BPW-6+7 alone and BPW-1 alone
- Raw: `comparison/raw/rsd-bpw6-7-1-stack/`
- Smoke: Fibonacci + PerformanceCounter **OK**

## Headline scores

| Suite | Default | BPW-1 | BPW-6+7 | **Stack** | vs default |
|-------|---------|-------|---------|-----------|------------|
| CoreMark/MHz | 3.060285 | 3.094251 | **3.097193** | 3.072565 | **+0.40%** |
| Dhrystone DMIPS/MHz | 2.485103 | 2.476102 | 2.532254 | **2.533934** | **+1.97%** |

## Counters (whole-sim)

| Suite | Metric | Default | BPW-6+7 | Stack |
|-------|--------|---------|---------|-------|
| CoreMark | IPC | 0.842916 | 0.847808 | 0.844083 |
| CoreMark | br miss / MPKI | 7160 / 22.107 | 7018 / 21.668 | 7129 / 22.011 |
| CoreMark | br@decode / MPKI | 4495 / 13.879 | 3915 / 12.088 | 4053 / 12.514 |
| Dhrystone | IPC | 1.361618 | 1.389398 | 1.388798 |
| Dhrystone | br miss / MPKI | 2371 / 3.349 | 2229 / 3.148 | 2249 / 3.176 |
| Dhrystone | br@decode / MPKI | 7101 / 10.029 | 4381 / 6.188 | 4300 / 6.073 |

## Interpretation

- **Not additive.** Stacking BPW-1 on BPW-6+7 **regresses CoreMark** vs BPW-6+7 alone
  (+1.21% → +0.40%) while Dhrystone stays essentially flat with BPW-6+7 (+1.97% vs +1.90%).
- Whole-sim CoreMark branch / decode-redirect counters also move the wrong way vs BPW-6+7.
- Likely interaction: with fetch-RAS already cutting wrong-path pollution, BPW-1’s
  aggressive “mispred-bundle only” / queue-discard filter over-suppresses useful PHT/BTB
  updates on CoreMark.
- For MyCPU: keep **BPW-6+7 as primary**; treat BPW-1 as **solo/alternate**, not a default
  stack on top of fetch-RAS until proven otherwise (or redesign as true commit-time update).

## Status

- Experiment closed; RSD reverted to freeze baseline.
- Stacked patch kept for reproduction (apply on top of freeze only).
