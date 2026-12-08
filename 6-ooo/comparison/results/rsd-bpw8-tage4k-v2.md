# BPW-8 TinyTAGE v2 vs freeze (D-048)

Fixes vs D-041/D-045 RTL:
1. Gshare-matched **1-cycle** registered table read (v1 had an *extra* register → direction lagged BTB/GH)
2. GH snapshot = `regBrGlobalHistory` (undelayed, like Gshare)
3. **Valid bit** on tagged entries (no false hits on `tag==0` after reset)
4. Classic **useful-bit** update (only when provider ≠ alt)

Patch: `comparison/rsd-patches/experiments/BPW-8-tage4k-v2.patch`  
RTL source: `comparison/rsd-patches/experiments/Tage.sv`

## CoreMark ×10

| Config | CoreMark/MHz | Fair IPC | Δ |
|--------|-------------:|---------:|--:|
| freeze | 3.199909 | 0.959545 | — |
| TAGE v2 | 3.640188 | 1.091570 | **+13.759%** |
| TAGE v1 (D-045) | — | — | **−15.287%** |

## CoreMark ×1 / Dhrystone (fixed-lat benches)

| Config | CoreMark/MHz | Δ CM | DMIPS/MHz | Δ Dhry | CM br MPKI | Dhry br MPKI |
|--------|-------------:|-----:|----------:|-------:|-----------:|-------------:|
| freeze | 3.177175 | — | 2.475650 | — | 21.631 | 3.361 |
| TAGE v2 | 3.587084 | **+12.90%** | 2.353521 | **−4.93%** | 13.039 | 6.003 |

Noise floor ~±2% (D-044). level-1: PASS.

## Takeaway

- D-047 software model was right: a working TinyTAGE **beats** freeze gshare on CoreMark by a wide margin.
- D-041/D-045 losses were **RTL timing bugs**, not “4 Kbit is too small”.
- Dhrystone still regresses (−4.9%); br MPKI rises — keep **fetch-RAS (BPW-6+7)** as the Dhry/call-ret tool; TAGE is the CoreMark/complex-history tool.
- MyCPU BP plan: RAS restore + fetch-RAS first; ship a **v2-class TAGE** (not v1) when adding direction predictor beyond gshare.
