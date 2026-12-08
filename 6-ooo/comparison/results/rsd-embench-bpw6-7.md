# Embench A/B: freeze vs BPW-6+7 (D-046 / D-044)

Same hex per bench; only RTL changes. Soft-float not included.
Benches: crc32, edn, slre, huffbench, nettle-sha256, nsichneu, sglib-combined, wikisort, picojpeg

| Bench | Freeze IPC | BPW-6+7 IPC | Δ |
|-------|----------:|------------:|--:|
| crc32 | 1.573347 | 1.570079 | -0.208% |
| edn | 1.637783 | 1.637814 | +0.002% |
| slre | 0.920183 | 1.021970 | +11.062% |
| huffbench | 0.700792 | 0.703272 | +0.354% |
| nettle-sha256 | 0.410959 | 0.411779 | +0.200% |
| nsichneu | 0.148647 | 0.148647 | +0.000% |
| sglib-combined | 0.471216 | 0.475066 | +0.817% |
| wikisort | 0.632477 | 0.634037 | +0.247% |
| picojpeg | 1.126041 | 1.152252 | +2.328% |

**Geo-mean freeze:** 0.686948  
**Geo-mean BPW-6+7:** 0.697872  
**Geo-mean Δ:** +1.590%

Compare to layout noise floor ~±2% (D-044). CM×10 under 0002 was 0%.

## Takeaway

- **Geo-mean +1.6%** still inside the ~2% pad-noise bar — do not claim a suite-wide win.
- **slre +11%** and **picojpeg +2.3%** are outside / at the edge of that bar → fetch-RAS can
  still matter on call-heavy kernels; keep as MyCPU P1 *direction*, validate on more pads.
- **nsichneu 0%** — control-dominated, no RAS upside here.
