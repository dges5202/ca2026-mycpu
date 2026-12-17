# Memory renaming upper bound (idea I-21)

From `scripts/memren_stats.py` (2026-12-18): RSD's Verilator model runs each program with its per-commit
register CSV; each load's and store's address comes from the registers before it. Embench: the timed
region only (start_trigger to stop_trigger); CoreMark (RSD's build, 324k instructions) and MyCPU's
Dhrystone: the whole run. An upper bound: no window or table limit, and "64 instructions before" stands
for "still in flight" (RSD's ROB has 64 entries).

| Program | Instructions | loads /1000 | fwd<=32 % | fwd<=64 % | same % | pred % | wrong % |
|---|---|---|---|---|---|---|---|
| Coremark | 324413 | 178 | 5.9 | 7.7 | 7.7 | 5.2 | 2.4 |
| MycpuDhrystone | 1181061 | 212 | 5.0 | 7.7 | 7.7 | 7.6 | 0.0 |
| aha-mont64 | 4530833 | 2 | 19.1 | 19.1 | 19.1 | 19.0 | 0.0 |
| crc32 | 4005400 | 87 | 50.0 | 50.0 | 50.0 | 49.9 | 0.1 |
| cubic | 7685347 | 87 | 29.2 | 45.4 | 45.4 | 21.3 | 24.1 |
| edn | 3433954 | 257 | 0.2 | 0.2 | 0.2 | 0.2 | 0.1 |
| huffbench | 2625575 | 138 | 0.6 | 1.2 | 1.2 | 0.4 | 0.8 |
| matmult-int | 4368164 | 206 | 0.0 | 0.0 | 0.0 | 0.0 | 0.0 |
| minver | 4872954 | 85 | 13.0 | 36.5 | 36.5 | 26.7 | 9.8 |
| nbody | 3048390 | 44 | 0.0 | 14.1 | 14.1 | 9.5 | 4.7 |
| nettle-aes | 4350883 | 181 | 0.0 | 0.1 | 0.1 | 0.0 | 0.1 |
| nettle-sha256 | 4382880 | 94 | 4.7 | 9.0 | 9.0 | 9.0 | 0.0 |
| nsichneu | 2236752 | 548 | 0.6 | 1.2 | 1.2 | 1.2 | 0.0 |
| picojpeg | 3593246 | 143 | 6.0 | 11.9 | 11.9 | 9.4 | 2.5 |
| qrduino | 2830089 | 173 | 5.9 | 6.8 | 6.8 | 3.6 | 3.2 |
| sglib-combined | 2350307 | 237 | 15.0 | 21.6 | 21.6 | 11.5 | 10.1 |
| slre | 2432575 | 178 | 14.1 | 21.4 | 21.4 | 18.7 | 2.6 |
| st | 3922762 | 57 | 0.1 | 21.7 | 21.7 | 20.7 | 1.0 |
| statemate | 1999405 | 165 | 6.0 | 8.3 | 8.3 | 8.3 | 0.0 |
| ud | 917889 | 308 | 1.6 | 13.6 | 13.6 | 7.8 | 5.8 |
| wikisort | 1321532 | 114 | 3.2 | 12.0 | 12.0 | 10.4 | 1.6 |
| **Embench all** | 64908937 | 141 | 7.6 | 12.6 | 12.6 | 9.0 | 3.6 |

% of loads. fwd: one store wrote all its bytes, at most 32 / 64 instructions before. same: same address and size. pred: same, and its last pairing named that store pc. wrong: the last pairing named a store pc but this time there was none from it.
Embench distance store -> load (instructions, buckets of 8, of fwd<=64): 0-7: 7%, 8-15: 24%, 16-23: 16%, 24-31: 12%, 32-39: 9%, 40-47: 7%, 48-55: 9%, 56-63: 14%, 64-71: 3%
