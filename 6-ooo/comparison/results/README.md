# Results index

Every table here comes from a script run on the pinned RSD v1.2.0 freeze or on this project's core; the script is named in each file.
The `rsd-*.md` files are written by those scripts (a rerun overwrites them), so they stay separate files. This page is the map.
Method and commands: [`docs/ooo-harness.md`](../../../docs/ooo-harness.md); configurations: [`docs/ooo-configs.md`](../../../docs/ooo-configs.md).

## The comparison itself (this project's core against RSD)

| File | What it holds |
|------|---------------|
| [`ipc.csv`](ipc.csv) | Fair IPC (Δminstret / Δmcycle) of RSD and the configurations, per program |
| [`m7-best.md`](m7-best.md), [`m7-coremark.csv`](m7-coremark.csv), [`m7-baseline.csv`](m7-baseline.csv) | M7: `TageWidth4Alu4Slot`, chosen on CoreMark alone ([D-115](../../decision.md)), against RSD and `RsdMatched`. Since 2026-12-21 the best configuration is the 3-wide `TageWidth3Alu3Slot` ([D-119](../../decision.md)); see [`docs/ooo-configs.md`](../../../docs/ooo-configs.md) |
| [`m7-attribution.md`](m7-attribution.md) | Which change (TAGE, fetch across lines, width, window) gives how much, on CoreMark |
| [`coremark-gap.md`](coremark-gap.md), [`embench-gap.md`](embench-gap.md) | Where `RsdMatched` and RSD still differ, and why |
| [`m7-cycle-accounting.md`](m7-cycle-accounting.md), [`m7-counters.md`](m7-counters.md), [`m7-events-best.csv`](m7-events-best.csv) | Cycle accounting and event counters (the `mcycle` partition) |
| [`pc-stream.csv`](pc-stream.csv) | Whether both cores commit the same PCs in the timed region, per program |
| [`m9-vivado.md`](m9-vivado.md) | M9: area and place and route on the xc7z020 (the table of the first run of 2026-12-21; the later timing runs are in `decision.md` D-120 to D-125 and in the HackMD log) |
| [`fusion-pairs.md`](fusion-pairs.md), [`memory-renaming.md`](memory-renaming.md) | Upper bounds measured for two parked ideas (I-8, I-21) |

## RSD alone: baseline and measurement floor

| File | What it holds |
|------|---------------|
| [`rsd-default-2026-12-08.md`](rsd-default-2026-12-08.md), [`rsd-default-bp-baseline.md`](rsd-default-bp-baseline.md) | Counters and branch / cache MPKI of the default RSD |
| [`rsd-default-fixedlat.md`](rsd-default-fixedlat.md), [`rsd-fair-ipc-fixedlat.md`](rsd-fair-ipc-fixedlat.md) | The freeze with a fixed memory latency ([D-042](../../decision.md)) and fair IPC from it |
| [`rsd-pad-noise.md`](rsd-pad-noise.md), [`rsd-embench-pad-ab.md`](rsd-embench-pad-ab.md) | Layout (pad) noise floor, about ±2 % ([D-044](../../decision.md)) |
| [`rsd-cycle-accounting.md`](rsd-cycle-accounting.md) | RSD's cycle accounting from its event counters |
| [`rsd-embench-size.md`](rsd-embench-size.md), [`rsd-embench-run.md`](rsd-embench-run.md) | Embench on RSD: fit in the ROM and timed run ([D-046](../../decision.md)) |

## Branch-predictor experiments inside RSD (BPW-n)

Patches: [`../rsd-patches/experiments/`](../rsd-patches/experiments/). Ranking: [`rsd-bp-experiments-leaderboard.md`](rsd-bp-experiments-leaderboard.md).

| Experiment | File |
|------------|------|
| BPW-1 filter wrong-path updates | [`rsd-bpw1-no-wrongpath-update.md`](rsd-bpw1-no-wrongpath-update.md) |
| BPW-2 PHT read-modify-write | [`rsd-bpw2-pht-rmw.md`](rsd-bpw2-pht-rmw.md) |
| BPW-3 BTB tag 4 to 8 bits | [`rsd-bpw3-btb-tag8.md`](rsd-bpw3-btb-tag8.md) |
| BPW-4 BTB allocate on not-taken | [`rsd-bpw4-btb-alloc-nt.md`](rsd-bpw4-btb-alloc-nt.md) |
| BPW-7 RAS restore; BPW-6+7 fetch-time RAS; the stack of 6+7+1 | [`rsd-bpw7-ras-restore.md`](rsd-bpw7-ras-restore.md), [`rsd-bpw6-7-fetch-ras.md`](rsd-bpw6-7-fetch-ras.md), [`rsd-bpw6-7-1-stack.md`](rsd-bpw6-7-1-stack.md) |
| BPW-6+7 on CoreMark x10 and on Embench | [`rsd-bpw6-7-cm10.md`](rsd-bpw6-7-cm10.md), [`rsd-embench-bpw6-7.md`](rsd-embench-bpw6-7.md) |
| BPW-8 TinyTAGE at 4 Kbit, v1, v2 and CoreMark x10 | [`rsd-bpw8-tage4k.md`](rsd-bpw8-tage4k.md), [`rsd-bpw8-tage4k-v2.md`](rsd-bpw8-tage4k-v2.md), [`rsd-bpw8-tage4k-cm10.md`](rsd-bpw8-tage4k-cm10.md) |
| Software model: gshare against TinyTAGE on RSD's branch stream | [`rsd-bp-sw-tage-vs-gshare.md`](rsd-bp-sw-tage-vs-gshare.md) |

## Small sample traces

[`../kanata/`](../kanata/): 400-cycle Kanata logs of CoreMark for Konata (RSD, `RsdMatched`, `TageWidth4Alu4Slot`).
