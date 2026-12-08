# Embench pad-stable A/B: freeze vs BPW-6+7

Pads: [0, 8, 16, 32]. Benches: slre, picojpeg.
Method: `.skip N` after `_end` in `rsd-crt.s`; same pad hex for freeze and BPW-6+7.
Noise bar ~±2% (D-044).

## slre

| Pad | Freeze IPC | BPW-6+7 IPC | Δ |
|----:|----------:|------------:|--:|
| 0 | 0.920183 | 1.021970 | +11.062% |
| 8 | 0.933415 | 1.050784 | +12.574% |
| 16 | 0.943848 | 1.056149 | +11.898% |
| 32 | 0.958474 | 1.077043 | +12.371% |

Δ range: **+11.06% … +12.57%**; median **+12.37%** (noise bar ~±2%).
**Pad-stable win (>2% at every pad):** YES

## picojpeg

| Pad | Freeze IPC | BPW-6+7 IPC | Δ |
|----:|----------:|------------:|--:|
| 0 | 1.126041 | 1.152252 | +2.328% |
| 8 | 1.125311 | 1.144635 | +1.717% |
| 16 | 1.121303 | 1.143165 | +1.950% |
| 32 | 1.121434 | 1.142218 | +1.853% |

Δ range: **+1.72% … +2.33%**; median **+1.95%** (noise bar ~±2%).
**Pad-stable win (>2% at every pad):** NO

## Takeaway

- **slre** is a real fetch-RAS win: +11–13% across all pads, well above D-044 noise.
- **picojpeg** stays inside / at the ~2% floor once layout shifts — do not treat the pad=0
  +2.3% as pad-stable.
- Suite-wide Embench claim still needs the remaining integer A/B + geo-mean vs ±2% bar.

