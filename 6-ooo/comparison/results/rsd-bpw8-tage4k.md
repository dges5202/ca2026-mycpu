# Experiment BPW-8 — TinyTAGE @ 4 Kbit (same storage as RSD gshare)

- Decision: [D-030](../../decision.md) / [D-041](../../decision.md)
- Patch: [`../rsd-patches/experiments/BPW-8-tage4k.patch`](../rsd-patches/experiments/BPW-8-tage4k.patch)
  (source also mirrored: [`Tage.sv`](../rsd-patches/experiments/Tage.sv))
- Layout (exactly **4096 bit**):

  | Table | Entries | Fields | Bits | Hist |
  |-------|---------|--------|------|------|
  | Base  | 512 | 2b ctr | 1024 | 0 |
  | T1 | 128 | 3b+8b tag+1b u | 1536 | 5 |
  | T2 | 64 | 3+8+1 | 768 | 15 |
  | T3 | 64 | 3+8+1 | 768 | 44 |

- GH widened 10→44; `phtPrevValue` carries provider id (0..3).
- Register-array storage (Verilator probe); 1-cycle registered predict to match BTB.
- Raw: `comparison/raw/rsd-bpw8-tage4k/`
- Smoke: Fibonacci + PerformanceCounter **OK**

## Headline scores

| Suite | Default (gshare 4Kb) | TinyTAGE 4Kb | Δ |
|-------|----------------------|--------------|---|
| CoreMark/MHz | 3.060285 | 2.620037 | **−14.39%** |
| Dhrystone DMIPS/MHz | 2.485103 | **2.537911** | **+2.12%** |

## Counters (whole-sim)

| Suite | Metric | Default | TAGE | Δ |
|-------|--------|---------|------|---|
| CoreMark | IPC | 0.842916 | 0.747286 | −11% |
| CoreMark | br MPKI | 22.107 | **25.725** | worse |
| CoreMark | br@decode MPKI | 13.879 | 6.725 | better |
| Dhrystone | IPC | 1.361618 | 1.385478 | +1.8% |
| Dhrystone | br MPKI | 3.349 | 3.292 | ~same |
| Dhrystone | br@decode MPKI | 10.029 | 15.546 | worse |

## Interpretation

- **Same-storage TAGE does not beat gshare on CoreMark** in this first RSD probe; large CM
  regression with higher execute-path branch MPKI. Base table is only 512 vs gshare’s 2048
  entries — cold / capacity pressure is expected; tagged tables did not compensate on CM.
- Dhrystone improves slightly (+2%) despite worse decode redirects — treat as weak positive.
- For MyCPU / paper attribution (D-030): report this as the 4 Kbit TAGE vs gshare data point;
  do **not** enable TinyTAGE as a default win. Next levers if revisited: larger base, alt-pred
  hysteresis, longer CoreMark warmup (×10), or 16/64 Kbit configs.

## Status

- Experiment closed for now; RSD reverted to freeze (gshare + GH=10).
- Patch + `Tage.sv` kept for reproduction / later tuning.
