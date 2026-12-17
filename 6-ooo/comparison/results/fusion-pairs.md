# Fusion pair counts on Embench (idea I-8)

From `scripts/fusion_stats.py` (2026-12-17): RSD's Verilator model runs each Embench program built by
`scripts/rsd-run-embench.sh`; only the timed region (start_trigger to stop_trigger) is counted; the
instruction counts equal RSD's instret. Pairs overlap (`slli+add+lw` counts as slli+add and add+load).

| Bench | Instructions | lui+addi | auipc+addi | auipc+jalr | lui+load/store | slli+add | slli+srli | add+load | slt+branch | div+rem adjacent | div+rem within 16 | div/rem ops |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| aha-mont64 | 4530833 | 0.0 | 0.0 | 0.0 | 0.0 | 0.0 | 0.0 | 0.0 | 0.0 | 0.0 | 0.0 | 0.0 |
| crc32 | 4005400 | 86.9 | 0.0 | 0.0 | 43.5 | 43.5 | 43.5 | 43.5 | 0.0 | 0.0 | 0.0 | 0.0 |
| cubic | 7685347 | 5.0 | 0.5 | 0.0 | 1.3 | 0.1 | 1.6 | 0.2 | 0.0 | 1.6 | 1.6 | 3.2 |
| edn | 3433954 | 0.0 | 0.0 | 0.0 | 0.0 | 3.8 | 2.4 | 0.0 | 0.0 | 0.0 | 0.0 | 0.0 |
| huffbench | 2625575 | 0.0 | 0.0 | 0.0 | 0.0 | 28.0 | 0.0 | 13.6 | 0.0 | 0.0 | 0.0 | 0.0 |
| matmult-int | 4368164 | 0.0 | 0.0 | 0.0 | 0.0 | 0.0 | 0.0 | 0.0 | 0.0 | 0.0 | 0.0 | 0.0 |
| minver | 4872954 | 10.3 | 0.6 | 0.0 | 0.7 | 0.9 | 0.0 | 0.1 | 0.0 | 3.6 | 3.6 | 7.3 |
| nbody | 3048390 | 3.9 | 0.3 | 0.0 | 0.0 | 0.1 | 1.3 | 0.0 | 0.0 | 1.3 | 1.3 | 2.7 |
| nettle-aes | 4350883 | 0.3 | 0.0 | 0.0 | 0.0 | 0.9 | 0.0 | 4.0 | 0.0 | 0.0 | 0.0 | 0.9 |
| nettle-sha256 | 4382880 | 0.1 | 0.0 | 0.0 | 0.0 | 0.0 | 0.0 | 0.0 | 0.0 | 0.0 | 0.0 | 0.0 |
| nsichneu | 2236752 | 0.0 | 0.0 | 0.0 | 0.0 | 0.0 | 0.0 | 0.0 | 0.0 | 0.0 | 0.0 | 0.0 |
| picojpeg | 3593246 | 0.0 | 0.0 | 0.0 | 1.8 | 19.2 | 28.9 | 1.5 | 0.0 | 0.0 | 0.0 | 0.0 |
| qrduino | 2830089 | 0.0 | 0.0 | 0.0 | 0.9 | 0.5 | 0.0 | 41.8 | 0.0 | 0.0 | 0.0 | 0.0 |
| sglib-combined | 2350307 | 0.0 | 0.0 | 0.0 | 11.1 | 7.0 | 0.0 | 12.8 | 0.0 | 0.0 | 0.0 | 3.7 |
| slre | 2432575 | 0.0 | 0.0 | 0.0 | 0.0 | 0.0 | 0.0 | 1.2 | 0.0 | 0.0 | 0.0 | 0.0 |
| st | 3922762 | 7.5 | 2.4 | 0.0 | 0.0 | 0.7 | 4.0 | 0.0 | 0.0 | 2.7 | 2.7 | 6.1 |
| statemate | 1999405 | 4.9 | 0.0 | 0.0 | 76.6 | 0.0 | 0.0 | 0.0 | 0.0 | 0.0 | 0.0 | 0.0 |
| ud | 917889 | 0.0 | 0.0 | 0.0 | 0.0 | 0.0 | 0.0 | 0.0 | 0.0 | 0.0 | 0.0 | 33.8 |
| wikisort | 1321532 | 6.4 | 1.6 | 0.0 | 3.9 | 0.1 | 6.7 | 0.0 | 0.0 | 3.6 | 3.6 | 7.3 |
| **all** | 64908937 | 7.7 | 0.3 | 0.0 | 5.9 | 5.5 | 5.0 | 5.9 | 0.0 | 0.8 | 0.8 | 2.2 |

Per 1000 instructions. Same 8-byte line, per 1000: lui+addi 3.9, auipc+addi 0.1, auipc+jalr 0.0, lui+load/store 1.3, slli+add 5.1, slli+srli 1.2, add+load 1.5, slt+branch 0.0

