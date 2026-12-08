# Experiment BPW-6+7 — fetch-time RAS + RAS restore on RSD

- Decision: [D-032](../../decision.md) / [D-035](../../decision.md)
- Patch: [`../rsd-patches/experiments/BPW-6-7-fetch-ras.patch`](../rsd-patches/experiments/BPW-6-7-fetch-ras.patch)
  (includes BPW-7 plumbing + BPW-6)
- Idea:
  - **BPW-7:** full RAS snapshot on `BranchPred`/`BranchResult`; restore on execute mispredict
  - **BPW-6:** BTB remembers `isReturn`; on BTB-hit taken return, fetch/NextPC use RAS TOS
    instead of BTB’s last target; `rasTop` exported from decode RAS
- Control: freeze default; also compare to BPW-7-only ([`rsd-bpw7-ras-restore.md`](rsd-bpw7-ras-restore.md))
- Raw: `comparison/raw/rsd-bpw6-7-fetch-ras/`
- Smoke: Fibonacci + PerformanceCounter **OK**

## Headline scores

| Suite | Default | BPW-7 only | **BPW-6+7** | vs default |
|-------|---------|------------|-------------|------------|
| CoreMark/MHz | 3.060285 | 3.084887 | **3.097193** | **+1.21%** |
| Dhrystone DMIPS/MHz | 2.485103 | 2.384911 (−4%) | **2.532254** | **+1.90%** |

## Counters (whole-sim)

| Suite | Metric | Default | BPW-6+7 | Δ |
|-------|--------|---------|---------|---|
| CoreMark | IPC | 0.842916 | 0.847808 | +0.6% |
| CoreMark | br miss / MPKI | 7160 / 22.107 | 7018 / 21.668 | −2.0% miss |
| CoreMark | br@decode / MPKI | 4495 / 13.879 | 3915 / 12.088 | −12.9% |
| Dhrystone | IPC | 1.361618 | 1.389398 | +2.0% |
| Dhrystone | br miss / MPKI | 2371 / 3.349 | 2229 / 3.148 | −6.0% miss |
| Dhrystone | br@decode / MPKI | 7101 / 10.029 | **4381 / 6.188** | **−38.3%** |

## Interpretation

- **BPW-7 alone** helped CoreMark but hurt Dhrystone (more decode redirects).
- **Adding fetch-time RAS (BPW-6)** flips Dhrystone positive and further helps CoreMark;
  Dhrystone `br@decode` drops sharply — returns are predicted correctly at fetch, so decode
  no longer has to fix BTB’s stale return target as often.
- For MyCPU: RAS restore remains a **spec requirement**; **fetch-time RAS is a high-value
  improvement** to enable after RSD-matched (pair with restore). This is stronger evidence
  than BPW-3 (null) for early post-M6 wins under D-028.

## Status

- Experiment closed; RSD reverted to freeze baseline.
- Patch kept for reproduction (apply on top of freeze only).
