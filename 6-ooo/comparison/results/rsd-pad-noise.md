# Layout pad-noise floor (D-044)

**Freeze only** (0001 + 0002 minstret). No BP RTL change.  
Method: `.skip N` after `_end` in `rsd-crt.s` (PC_GOAL stays @ 0x1004).  
Script: `scripts/rsd-run-pad-noise.sh`. Raw: `comparison/raw/rsd-pad-noise*/`.

## Results

| Pad (B) | CoreMark/MHz | CM fair IPC | Δ score vs 0 | Dhrystone DMIPS/MHz | Dhry fair IPC | Δ score vs 0 |
|--------:|-------------:|------------:|-------------:|-------------------:|--------------:|-------------:|
| 0 | 3.167253 | 0.949793 | 0 | 2.455999 | 1.419797 | 0 |
| 4 | 3.137934 | 0.941001 | **−0.93%** | 2.438009 | 1.409397 | −0.73% |
| 8 | 3.101804 | 0.930166 | **−2.07%** | 2.453818 | 1.418536 | −0.09% |
| 16 | 3.144041 | 0.942832 | −0.73% | 2.453818 | 1.418536 | −0.09% |
| 32 | 3.161855 | 0.948174 | −0.17% | 2.456195 | 1.419910 | +0.01% |
| 64 | 3.104134 | 0.930865 | **−1.99%** | 2.403919 | 1.389690 | **−2.12%** |

## Noise floor (claim threshold)

| Bench | Score range vs pad0 | Fair IPC range vs pad0 |
|-------|---------------------|-------------------------|
| CoreMark | **~2.07%** | **~2.07%** |
| Dhrystone | **~2.13%** | **~2.13%** |

**Rule (D-044):** do not claim a BP / µarch win unless the delta **exceeds ~±2%** on that bench (or is reproduced across pads / longer runs / Embench). Smaller singles are layout-sensitive noise.

## Implications for existing leaderboard (D-042 fixed-lat)

| Experiment | CM Δ | Dhry Δ | vs ~2% floor |
|------------|------|--------|--------------|
| BPW-6+7 | +0.74% | +2.10% | CM **inside** noise; Dhry **at** edge |
| BPW-6+7+1 | +0.24% | +2.34% | CM noise; Dhry barely above |
| BPW-1 | +0.38% | +0.26% | both noise |
| BPW-7 | −0.50% | +0.25% | noise |
| BPW-4 | −4.70% | ~0% | CM **real regress** |
| BPW-8 (1-iter) | −7.55% | −5.14% | both **real regress** (still re-check @ CM×10, D-045) |

Fetch-RAS remains the best *direction*, but **absolute % on 1-iter CoreMark is not yet a solid win** until longer runs / Embench / pad-stable measurement.
