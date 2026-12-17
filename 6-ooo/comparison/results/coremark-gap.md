# CoreMark fair-IPC gap (M6) — MyCPU +12.9% vs RSD

Numbers from [`ipc.csv`](ipc.csv) (2026-12-18):

| Side | Δinstret | Δmcycle | Fair IPC |
|------|---------:|--------:|---------:|
| MyCPU `RsdMatched` | 299893 | 279935 | **1.0713** |
| RSD freeze +0002 | 299879 | 316006 | **0.9490** |
| Δ IPC | | | **+12.89%** |

Same External CoreMark rev `d5fad6bd`, `ITERATIONS=1`, `-O3 -fno-builtin`. Timed-region
**instret matches within 14 instructions** → same work; MyCPU finishes in fewer cycles.

## Why this is outside the 5% bar (D-085)

D-085 allows a larger gap only if explained before M7. Leading causes (not mutually exclusive):

1. **Intentional microarch differs** ([`docs/02`](../../docs/02-rsd-matched-params.md)):
   - **RAS full snapshot** (D-012) vs RSD’s no RAS restore — CoreMark has call/return traffic;
     RSD cycle accounting puts **br_miss ~21 MPKI / ~24% of cycles** on CoreMark×10
     ([`rsd-cycle-accounting.md`](rsd-cycle-accounting.md)). Better RAS recovery on MyCPU
     can cut mispredict waste without changing retired instruction count.
   - **Ordering violation recover-from-load** (D-015) vs RSD store-refetch — fewer wasted
     instructions after a dependence miss (low event rate on CoreMark, secondary).
   - **CAM IQ wakeup** (D-009) vs RSD producer matrix — latency/select differences can
     change issue bubbles without changing the timed instret stream.

2. **Not explained by compiler flags** — rebuilt MyCPU with RSD’s `-O3 -fno-builtin`;
   instret alignment confirms the gap is microarchitectural, not “different binary work.”

3. **Dhrystone contrast** — same-source Dhrystone is only **+2.7%** (inside 5%). That suite
   is less branch-miss heavy (~4 br_miss MPKI on RSD). Supports “frontend/mispredict”
   as the main CoreMark lever rather than ALU throughput alone.

## Next measurements (optional, before claiming closed)

- Kanata / commit-PC match on CoreMark timed region (M6 exit).
- Export MyCPU br_miss / br@decode MPKI on the same binary and compare to RSD’s counters.
- Ablation after M6: turn off RAS restore on MyCPU and re-measure CoreMark IPC.

## Status

**Do not claim “within 5% on CoreMark” yet.** Recorded as explained-in-progress for M6;
close or finish the write-up before M7 config pick.
