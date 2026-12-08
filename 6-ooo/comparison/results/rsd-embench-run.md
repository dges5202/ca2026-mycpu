# Embench Verilator timed run (freeze, D-046)

Board: `bench/embench-rsd/` (`mcycle`/`minstret` triggers + serial report).
Config: RSD freeze + 0002, `WARMUP_HEAT=1`. First 9: `MAX_INSN=20e6`; large 6: `MAX_INSN=80e6`.
Script: `scripts/rsd-run-embench.sh`.

| Bench | Cycles | Instret | Fair IPC | Verify | RunTest |
|-------|-------:|--------:|---------:|--------|---------|
| crc32 | 2545782 | 4005398 | 1.573347 | OK | rc=0 |
| matmult-int | 3097695 | 4368162 | 1.410133 | OK | rc=0 |
| aha-mont64 | 3738413 | 4530831 | 1.211966 | OK | rc=0 |
| edn | 2096708 | 3433952 | 1.637783 | OK | rc=0 |
| ud | 917205 | 917887 | 1.000744 | OK | rc=0 |
| slre | 2643574 | 2432573 | 0.920183 | OK | rc=0 |
| statemate | 1286865 | 1999403 | 1.553701 | OK | rc=0 |
| nettle-sha256 | 10665001 | 4382878 | 0.410959 | OK | rc=0 |
| huffbench | 3746582 | 2625573 | 0.700792 | OK | rc=0 |
| nettle-aes | 4199186 | 4350881 | 1.036125 | OK | rc=0 |
| nsichneu | 15047423 | 2236750 | 0.148647 | OK | rc=0 |
| picojpeg | 3191042 | 3593244 | 1.126041 | OK | rc=0 |
| qrduino | 4783802 | 2830087 | 0.591598 | OK | rc=0 |
| sglib-combined | 4987747 | 2350305 | 0.471216 | OK | rc=0 |
| wikisort | 2089450 | 1321530 | 0.632477 | OK | rc=0 |

**Geo-mean fair IPC (15 benches): 0.825**

## Notes

- Raw: `comparison/raw/rsd-embench-run/<bench>/`
- Generated test dirs (gitignored via `third_party/rsd`): `Verification/TestCode/Embench/`
- Soft-float (cubic/minver/nbody/st) still excluded
- Lowest IPC: **nsichneu 0.149** (control-heavy); also weak: nettle-sha256 0.411, sglib 0.471
- This is the RSD freeze baseline for later MyCPU / BP A/B on Embench
