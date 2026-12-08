# RSD default — branch / cache counter baseline (whole-sim)

Config: freeze + Ubuntu GCC 13.2 + picolibc. Extracted with
[`scripts/rsd-extract-counters.py`](../../scripts/rsd-extract-counters.py) from
`comparison/raw/rsd-default/`.

**Caveat:** MPKI uses whole-sim commits (includes boot). Fine for ranking BP fixes on
RSD; not the M6 fair timed-region IPC protocol.

| Workload | commits | cycles | IPC (whole-sim) | br miss | br MPKI | br@decode | br@decode MPKI | I$ miss | I$ MPKI |
|----------|---------|--------|-----------------|---------|---------|-----------|----------------|---------|---------|
| CoreMark | 323882 | 384240 | 0.842916 | 7160 | 22.107 | 4495 | 13.879 | 3440 | 10.621 |
| Dhrystone | 708040 | 519999 | 1.361618 | 2371 | 3.349 | 7101 | 10.029 | 809 | 1.143 |
| Fibonacci | 482 | 1709 | 0.282036 | 8 | 16.598 | 13 | 26.971 | 68 | 141.079 |
| PerformanceCounter | 898 | 5853 | 0.153426 | 16 | 17.817 | 112 | 124.722 | 347 | 386.414 |

## Timed scores (unchanged from earlier capture)

| Workload | Score |
|----------|-------|
| CoreMark (`ITERATIONS=1`) | 3.060285 CoreMark/MHz (326767 cycles) |
| Dhrystone (`DHRY_ITERS=2000`) | 2.485103 DMIPS/MHz (458051 cycles) |

## Reading for BP experiments

- CoreMark: execute-path branch misses and decode-detected misses are both large → BTB
  partial-tag / fetch-vs-decode mismatch (BPW-3 / BPW-4 / BPW-6) are plausible first levers.
- Dhrystone: execute `br MPKI` already low (~3.3); decode-detected misses dominate → tag /
  decode redirect experiments may move the needle more than gshare alone.
- Tiny programs (Fibonacci / PerformanceCounter): MPKI dominated by boot / I$ cold; do not
  use them to rank BP improvements.
