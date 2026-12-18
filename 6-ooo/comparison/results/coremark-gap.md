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

## Measured: branch mispredicts (2026-12-18)

MyCPU: `Core.io.brMissExec` (mispredict found at execute, non-squashed) and `brMissDecode`
(decode-stage redirect), counted whole-sim in `BenchRunSpec` (`BENCH_ONLY=coremark,dhrystone`).
RSD: `Num of branch prediction misses` (= recovery with `REFETCH_TYPE_BRANCH_TARGET`) and
`... detected on decode` from the Verilator log — the two definitions match.
MPKI = 1000 × events / committed ops, whole simulation including boot.

| Workload | Side | commits | br_miss | br MPKI | br@decode | dec MPKI |
|----------|------|--------:|--------:|--------:|----------:|---------:|
| CoreMark ×1 | MyCPU | 324785 | 4629 | **14.25** | 500 | **1.54** |
| CoreMark ×1 | RSD (own build, `rsd-default-fixedlat`) | 323882 | 7006 | **21.63** | 4350 | **13.43** |
| Dhrystone (same source) | MyCPU | 1100971 | 4361 | **3.96** | 11278 | **10.24** |
| Dhrystone (same source) | RSD (`rsd-mycpu-dhrystone`) | 1181061 | 7291 | **6.17** | 18023 | **15.26** |

Findings:

- On CoreMark MyCPU has **34 % fewer exec mispredicts** and **~9× fewer decode redirects**;
  total frontend redirects 5129 vs 11356. At ~10–13 cycles per exec miss and ~4–5 per decode
  redirect that is roughly 45–50 k cycles, vs a whole-sim gap of ~53 k (314 k vs 368 k).
  So the CoreMark gap is almost entirely **fewer mispredicts**, not issue/select throughput.
- Dhrystone also shows fewer redirects on MyCPU (−36 % exec, −33 % decode), but there the
  IPC delta is only +2.7 %, so the effect there is smaller / partly offset.
- Because RSD’s predictor is the thing being matched, this is a **predictor-behaviour
  difference, not just RAS snapshot restore**: the decode-redirect count (500 vs 4350) is the
  biggest outlier and points at BTB/target handling (e.g. direct jal/branch targets known
  at fetch on MyCPU, BTB alloc/tag/update policy) rather than only returns.
  Not yet root-caused; cause candidates still to be tested (D-012 RAS restore, D-073/D-075
  deferred training, BTB alloc/aliasing, wrong-path update).

## Next steps (not done)

- Root-cause the decode-redirect gap (e.g. dump BTB hit/miss per branch class on MyCPU vs the
  RSD `rsd-brtrace` run in `comparison/raw/rsd-brtrace`).
- Kanata / commit-PC match on CoreMark timed region (M6 exit).
- Ablation: turn off RAS restore / match RSD BTB policy on MyCPU and re-measure.

## Status

**Do not claim “within 5% on CoreMark” yet.** The gap is explained to the mispredict level
(MyCPU predicts better than the RSD it should match); fixing it means either aligning the
predictor to RSD (Phase 1 intent) or recording it as an intentional difference (decision needed).
