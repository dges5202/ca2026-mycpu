# Longer CoreMark check — BPW-6+7 vs freeze (ITERATIONS=10)

- Decision: [D-040](../../decision.md)
- Script: [`scripts/rsd-run-coremark-iters.sh`](../../scripts/rsd-run-coremark-iters.sh)
- Patch under test: [`../rsd-patches/experiments/BPW-6-7-fetch-ras.patch`](../rsd-patches/experiments/BPW-6-7-fetch-ras.patch)
- Raw: `comparison/raw/rsd-default-cm10/`, `comparison/raw/rsd-bpw6-7-cm10/`
- Note: CoreMark `crcfinal` depends on iteration count; `serial.ref.txt` stays ITER=1.
  Score is taken from the `RSD benchmark:` mcycle line after “Correct operation validated”.

## Headline (timed region)

| Config | CoreMark/MHz (10 iters) | vs freeze-10 | vs own 1-iter Δ |
|--------|-------------------------|--------------|-----------------|
| freeze | 3.093128 (3232973 cy) | 0 | (1-iter was 3.060285) |
| **BPW-6+7** | **3.128239** (3196687 cy) | **+1.14%** | 1-iter was +1.21% |

## Whole-sim counters (10 iters)

| Metric | freeze-10 | BPW-6+7-10 | Δ |
|--------|-----------|------------|---|
| IPC | 0.918352 | 0.928573 | +1.1% |
| br MPKI | 20.896 | 20.431 | −2.2% |
| br@decode MPKI | 11.449 | **9.391** | **−18.0%** |

## Interpretation

- **Ranking holds.** Longer CoreMark still shows BPW-6+7 ahead by ~1.1%, close to the
  1-iter +1.21% headline — not a 1-iter artifact.
- Absolute CoreMark/MHz is higher at 10 iters than at 1 for both configs (cold structures
  warm inside the timed region). Prefer 10-iter when quoting steady-ish numbers; keep
  1-iter as the fast A/B screen used for the leaderboard.
- Embench still not wired; next optional probe is BPW-8 (TAGE @ 4 Kbit) or Embench fetch.

## Status

Documented; RSD reverted to freeze after the BPW-6+7-10 run.
