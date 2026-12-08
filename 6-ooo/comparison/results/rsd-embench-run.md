# Embench Verilator timed run (freeze, D-046)

Board: `bench/embench-rsd/` (`mcycle`/`minstret` triggers + serial report).  
Config: RSD freeze + 0002, `MAX_INSN=20e6`, `WARMUP_HEAT=1`, `CPU_MHZ=1`.  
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

**Geo-mean fair IPC (9 benches): 1.068**

## Notes

- Raw: `comparison/raw/rsd-embench-run/<bench>/`
- Generated test dirs (under gitignored `third_party/rsd`): `Verification/TestCode/Embench/`
- Soft-float (cubic/minver/nbody/st) still excluded; larger benches (nsichneu/picojpeg/…) not in this first timed set
- This is the RSD freeze baseline for later MyCPU / BP A/B on Embench
