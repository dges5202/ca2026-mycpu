# Experiment BPW-7 — RAS snapshot restore on RSD

- Decision: [D-032](../../decision.md) / [D-034](../../decision.md)
- Patch: [`../rsd-patches/experiments/BPW-7-ras-restore.patch`](../rsd-patches/experiments/BPW-7-ras-restore.patch)
- Idea: carry a full RAS snapshot on `BranchPred` / `BranchResult` from decode; on execute
  mispredict, restore RAS in `DecodedBranchResolver` (same timing style as Gshare history).
- Control: freeze default ([`rsd-default-bp-baseline.md`](rsd-default-bp-baseline.md))
- Raw: `comparison/raw/rsd-bpw7-ras-restore/`
- Smoke: Fibonacci + PerformanceCounter still **OK**

## Numbers

| Suite | Metric | Default | BPW-7 RAS restore | Δ |
|-------|--------|---------|-------------------|---|
| CoreMark | CoreMark/MHz (timed) | 3.060285 | **3.084887** | **+0.80%** |
| CoreMark | timed cycles | 326767 | 324161 | −2606 |
| CoreMark | whole-sim IPC | 0.842916 | 0.847428 | +0.5% |
| CoreMark | br miss / MPKI | 7160 / 22.107 | 7042 / 21.742 | −1.6% miss |
| CoreMark | br@decode / MPKI | 4495 / 13.879 | 4217 / 13.020 | −6.2% |
| Dhrystone | DMIPS/MHz (timed) | 2.485103 | **2.384911** | **−4.0%** |
| Dhrystone | timed cycles | 458051 | 477294 | +19243 |
| Dhrystone | whole-sim IPC | 1.361618 | 1.314373 | −3.5% |
| Dhrystone | br miss / MPKI | 2371 / 3.349 | 3737 / 5.278 | **+57% miss** |
| Dhrystone | br@decode / MPKI | 7101 / 10.029 | 9851 / 13.913 | **+39%** |

## Interpretation

- **Not a free win.** Spec still requires RAS restore on MyCPU ([D-012](../../decision.md) /
  [D-027](../../decision.md)); this experiment only asks “does stock RSD get faster if we add it?”
- CoreMark: small but real improvement (timed score + decode flushes down) — matches the story that
  wrong-path call/return pollution hurts some control flow.
- Dhrystone: clear regression — more execute and decode branch redirects. Likely interaction:
  restoring RAS changes return targets vs BTB, so decode corrects more often and/or execute sees
  more mismatches. Fetch still does **not** use RAS (BPW-6); restore alone can increase
  “BTB said X, RAS now says Y” churn.
- For MyCPU planning: keep RAS restore as **correctness / RSD-matched intentional diff**, do **not**
  expect it alone to beat RSD geo-mean. Next probe should be **BPW-6 (fetch-time RAS)** or
  measure whether restore+fetch-RAS together recovers Dhrystone.

## Status

- Experiment closed; RSD tree reverted to freeze (no RAS restore).
- Patch kept for reproduction.
