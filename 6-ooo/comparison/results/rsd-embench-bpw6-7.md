# Embench A/B: freeze vs BPW-6+7 (full integer set)

Same hex per bench; only RTL changes. Soft-float not included.
n=15 benches (first wave 9 + remainder 6). Noise floor ~±2% (D-044).

| Bench | Freeze IPC | BPW-6+7 IPC | Δ |
|-------|----------:|------------:|--:|
| aha-mont64 | 1.211966 | 1.214617 | +0.219% |
| crc32 | 1.573347 | 1.570079 | -0.208% |
| edn | 1.637783 | 1.637814 | +0.002% |
| huffbench | 0.700792 | 0.703272 | +0.354% |
| matmult-int | 1.410133 | 1.409906 | -0.016% |
| nettle-aes | 1.036125 | 1.036136 | +0.001% |
| nettle-sha256 | 0.410959 | 0.411779 | +0.200% |
| nsichneu | 0.148647 | 0.148647 | +0.000% |
| picojpeg | 1.126041 | 1.152252 | +2.328% |
| qrduino | 0.591598 | 0.591985 | +0.065% |
| sglib-combined | 0.471216 | 0.475066 | +0.817% |
| slre | 0.920183 | 1.021970 | +11.062% |
| statemate | 1.553701 | 1.534440 | -1.240% |
| ud | 1.000744 | 1.000528 | -0.022% |
| wikisort | 0.632477 | 0.634037 | +0.247% |

**Geo-mean freeze:** 0.824669  
**Geo-mean BPW-6+7:** 0.831958  
**Geo-mean Δ:** +0.884%

## Takeaway

- **Suite geo-mean +0.88%** is well inside the D-044 ~±2% pad-noise bar — **no suite-wide win**.
- Only clear outlier: **slre +11%**, and pad-stable across 0/8/16/32 (`rsd-embench-pad-ab.md`).
- **picojpeg +2.3%** at pad=0 is **not** pad-stable (median ~+1.95%).
- Remainder benches are ~0% (statemate −1.24% still inside noise).
- MyCPU P1 stays fetch-RAS as a **kernel-specific** direction (call/ret heavy), not a claimed Embench geo win.

Scripts: `rsd-embench-bpw67-ab.sh`, `rsd-embench-bpw67-ab-more.sh`, `rsd-embench-pad-ab.sh`.
