# RSD BP experiment leaderboard (freeze default = 0%)

**Authoritative table:** fixed memory latency ([D-042](../../decision.md),
`MEM_LATENCY_SIM_LATENCY_FLUCTUATION_RANGE = 1`).  
All: Verilator, Ubuntu GCC 13.2 + picolibc, CoreMark `ITERATIONS=1`, Dhrystone 2000 iters.  
Timed scores from RSD `RSD_BENCHMARK` (`mcycle` only). Every row: `test/level-1/run` **PASS**.  
Raw: `comparison/raw/*-fixedlat/`. Batch script: `scripts/rsd-rerun-bp-fixed-latency.sh`.

Freeze absolute scores: CoreMark **3.177175**/MHz, Dhrystone **2.475650** DMIPS/MHz.

| Rank | Experiment | CoreMark Δ | Dhrystone Δ | Notes |
|------|------------|------------|-------------|-------|
| 1 | **BPW-8 TinyTAGE v2 (D-048)** | **+12.90%** | **−4.93%** | CM×10 **+13.76%**; fixes v1 timing bug (D-047) |
| 2 | **BPW-6+7 fetch RAS + restore** | **+0.74%** | **+2.10%** | Best *balanced*; Embench slre pad-stable +11% |
| 3 | BPW-6+7+1 stack | +0.24% | **+2.34%** | Dhry slightly above #2; CM worse than #2 |
| 4 | BPW-1 no wrong-path update | +0.38% | +0.26% | Small; do not stack on RAS by default |
| 5 | BPW-7 RAS restore only | −0.50% | +0.25% | Spec-required |
| — | freeze default | 0 | 0 | 3.177 / 2.476 |
| — | BPW-3 BTB tag 4→8 | 0% | 0% | Still null |
| — | BPW-2 PHT RMW | −0.93% | +0.02% | Noise under random latency |
| — | BPW-4 BTB alloc on not-taken | **−4.70%** | −0.00% | Still regress |
| last | BPW-8 TinyTAGE v1 (D-041) | **−7.55%** | **−5.14%** | **Superseded by v2**; CM×10 was −15.3% (D-045) |

**CM×10 check (D-040 re-done under D-042):** freeze 3.190981 → BPW-6+7 **3.214305** (**+0.73%**).

**Fair IPC (D-043):** instrumentation on freeze+0002 — CoreMark IPC **0.949**, Dhrystone **1.433**.
BPW-6+7 spot-check: CM IPC +0.09% / Dhry IPC −0.91% ([`rsd-fair-ipc-fixedlat.md`](rsd-fair-ipc-fixedlat.md)).
Full BPW suite not yet re-run under `0002`; keep the mcycle table above until then.

## MyCPU takeaway (fixed-latency)

1. After RSD-matched: ship **fetch-time RAS + RAS restore** (balanced / call-ret; Embench slre).
2. Direction beyond gshare: ship **TAGE v2-class** (D-048), **not** v1 — CoreMark **+13%**; expect Dhry trade-off unless stacked carefully with RAS.
3. Optional solo **BPW-1**; do **not** default-stack on fetch-RAS without measuring.
4. Skip BPW-2 / tag8 / alloc-NT as IPC wins.

## Layout noise floor (D-044) — read % with this first

Pad probe under freeze: CoreMark / Dhrystone score & fair IPC swing **~±2.1%** just by
shifting `.text` (`comparison/results/rsd-pad-noise.md`).  
**BPW-6+7 CM +0.74% is inside that floor**; Dhry +2.10% is at the edge. Prefer CM×10,
Embench, or pad-stable deltas before calling a win.

**CM×10 under freeze+0002:** BPW-6+7 Δ **0.00%** (same cycles/IPC as freeze) —
see [`rsd-bpw6-7-cm10.md`](rsd-bpw6-7-cm10.md). Older +0.73% was on a different hex/layout.

**Embench A/B (9 benches):** geo-mean **+1.59%** (inside ~2% floor); **slre +11%**,
picojpeg +2.3% — see [`rsd-embench-bpw6-7.md`](rsd-embench-bpw6-7.md). Keep fetch-RAS as
MyCPU P1 direction; suite-wide win not proven.

## Random latency (superseded)

Previous table under `FLUCTUATION_RANGE = 10` (Claude review: ±1–4% unreliable). Kept for history only:

| Experiment | CM Δ (old) | Dhry Δ (old) |
|------------|------------|--------------|
| BPW-6+7 | +1.21% | +1.90% |
| BPW-1 | +1.11% | −0.36% |
| BPW-7 | +0.80% | **−4.03%** |
| BPW-2 | +0.72% | −0.32% |
| BPW-6+7+1 | +0.40% | +1.97% |
| BPW-3 | 0% | 0% |
| BPW-4 | −4.66% | −0.50% |
| BPW-8 | −14.39% | +2.12% |

Notable corrections after D-042: BPW-7 Dhrystone cliff was **noise**; BPW-2 “win” was **noise**; BPW-8 hurts both suites; BPW-6+7 remains #1 with smaller absolute %.
