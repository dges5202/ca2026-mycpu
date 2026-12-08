# RSD BP experiment leaderboard (freeze default = 0%)

All on Verilator, Ubuntu GCC 13.2 + picolibc, CoreMark `ITERATIONS=1`, Dhrystone 2000 iters.
Timed scores from RSD `RSD_BENCHMARK` (`mcycle` only).

| Rank | Experiment | CoreMark Δ | Dhrystone Δ | Notes |
|------|------------|------------|-------------|-------|
| 1 | **BPW-6+7 fetch RAS + restore** | **+1.21%** | **+1.90%** | Best overall; Dhry br@decode −38% |
| 2 | BPW-1 no wrong-path PHT/BTB update | +1.11% | −0.36% | Cheap; CM-only win |
| 3 | BPW-7 RAS restore only | +0.80% | −4.03% | Spec-required on MyCPU; not solo IPC |
| — | freeze default | 0 | 0 | 3.060 / 2.485 |
| — | BPW-3 BTB tag 4→8 | 0% | 0% | No movement |
| last | BPW-4 BTB alloc on not-taken | **−4.66%** | −0.50% | Conflicts with weak-taken PHT init |

## MyCPU takeaway (while waiting on T4)

1. After RSD-matched: ship **fetch-time RAS + RAS restore** together (D-035).
2. Optional: **BPW-1-style** update filtering.
3. Skip lone BTB tag widen / allocate-on-not-taken unless PHT policy changes.
4. TAGE (BPW-8) still unmeasured on RSD — later / paper config under 4 Kbit.
