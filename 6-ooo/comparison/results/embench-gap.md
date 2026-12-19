# Embench gaps over 5 % after D-098 (ud, slre, nsichneu)

Same binaries on both cores (D-097). MyCPU `RsdMatched` with D-098 (PHT gate and the two history flags); RSD v1.2.0
freeze. Cycles are the timed region (`perf: Cycles`); MyCPU and RSD columns from `ipc.csv`.

| bench | MyCPU cycles | RSD cycles | MyCPU vs RSD IPC | cause |
|-------|-------------:|-----------:|-----------------:|-------|
| ud | 816441 | 916930 | +12.3 % | RSD memory-order violations (a replayed store releases the predicted-dependent load) |
| slre | 2256252 | 2614737 | +15.9 % | code layout, RAS restore (D-012 / D-027), and more RSD mispredicts at the same addresses |
| nsichneu | 13054702 | 15043762 | +15.2 % | code layout only |

Whole-run event counts. MyCPU: `EmbenchRunSpec` prints `whole-sim: br_miss(exec) br@decode I$miss violations`
(`CoreSystem` outputs `brMissExec`, `brMissDecode`, `icMiss`, `violationCount`). RSD: the counters at the end of
`verilator.log`. RSD's `I$ misses` counts fetch stalls that begin on a missing line, not misses: on nsichneu it says
1447569, the I$ itself starts 1355009 misses (`ICTRACE-dump.patch`).

| bench | core | br miss (EX) | br@decode | I$ miss | violations |
|-------|------|-------------:|----------:|--------:|-----------:|
| ud | MyCPU | 252 | 91 | 578 | 4 |
| ud | RSD | 242 | | | 1479 |
| slre | MyCPU | 48986 | 24797 | 5388 | 7 |
| slre | RSD | 70881 | 56054 | 9960 (counter) | |
| nsichneu | MyCPU | 61794 | 112414 | 1184444 | 1 |
| nsichneu | RSD | 60576 | 82341 | 1355009 | 0 |

## Code layout

The two builds put the same code at different addresses: RSD's `benchmark_body` (and every function after it) is
`0x15e4` bytes above MyCPU's modulo 64 KiB (RSD `0x162c`, MyCPU `0x80000048`). `0x15e4` is 4 modulo 8, so the 8-byte
I$ lines and the 2-wide fetch groups cut the code at different instructions, and the I$ sets, PHT and BTB indexes
differ. Data is laid out differently too (RSD `.data` at `0x80000000`, MyCPU after `.rodata`).

`PAD=2588 scripts/rsd-run-embench-mycpu.sh` puts a 2588-byte `.text` object after `rsd-crt.o`, so RSD's
`benchmark_body` is at `0x2048`, MyCPU's address modulo 8 KiB (I$ sets, line cuts, PHT and BTB index; not the BTB tag
bits above, nor data). Raw: `comparison/raw/rsd-embench-mycpu-src-pad2588/`, `...-bpw7-pad2588/`. qrduino does
not fit RSD's ROM with the pad.

| bench | MyCPU | RSD | vs RSD | RSD, MyCPU's code alignment | vs that | same + RAS restore (BPW-7) | vs that |
|-------|------:|----:|-------:|----------------------------:|--------:|---------------------------:|--------:|
| aha-mont64 | 3906284 | 3748395 | -4.0 % | 3759012 | -3.8 % | 3757918 | -3.8 % |
| crc32 | 2686728 | 2550515 | -5.1 % | 2646098 | -1.5 % | 2646098 | -1.5 % |
| edn | 2091502 | 2115581 | +1.2 % | 2293976 | +9.7 % | 2293007 | +9.6 % |
| huffbench | 3631328 | 3567792 | -1.7 % | 3828068 | +5.4 % | 3828970 | +5.4 % |
| matmult-int | 2764673 | 2836209 | +2.6 % | 2779297 | +0.5 % | 2779427 | +0.5 % |
| nettle-aes | 3948838 | 4199846 | +6.4 % | 4215762 | +6.8 % | 4216181 | +6.8 % |
| nettle-sha256 | 10599170 | 10603140 | +0.0 % | 10603916 | +0.0 % | 10596970 | -0.0 % |
| nsichneu | 13054702 | 15043762 | +15.2 % | 13060810 | **+0.0 %** | 13060810 | +0.0 % |
| sglib-combined | 4573982 | 5023998 | +9.8 % | 5084446 | +11.2 % | 5016273 | +9.7 % |
| slre | 2256252 | 2614737 | +15.9 % | 2916397 | +29.3 % | 2636353 | +16.8 % |
| statemate | 1074328 | 1108985 | +3.2 % | 1138054 | +5.9 % | 1129442 | +5.1 % |
| ud | 816441 | 916930 | +12.3 % | 899851 | +10.2 % | 899851 | +10.2 % |
| geo-mean (12) | | | +4.42 % | | +5.83 % | | +5.22 % |

- So the per-bench gaps move by up to 14 points with the layout alone (slre, edn, huffbench); a single layout does
  not say whether a bench is within 5 %.
- nsichneu: at MyCPU's alignment RSD gives 13060810 cycles (+0.05 %), 1185074 I$ misses (MyCPU 1184444), 112426
  decode redirects (MyCPU 112414), 61630 EX mispredicts (MyCPU 61794). The whole gap is the layout.

## ud: RSD releases a predicted-dependent load when the store issues, before a replay

- RSD trace (`comparison/rsd-patches/experiments/MDPTRACE-dump.patch`: `MDPD` every dispatched load with its MDT
  prediction, `MDPL` / `MDPV` every violation with the load and store PC, `MDPS` every store that goes to the replay
  queue; raw in `comparison/raw/mdp-trace/`): 1478 of the 1479 violations are one pair in `ludcmp`, the store
  `0x1b34 sw a0,80(a2)` and the load `0x1724 lw s0,16(a3)` of the next outer iteration (same word).
- The load is predicted dependent on 2955 of its 2958 dispatches, so the MDT learns. It still violates.
- The store's data is the result of `div a0,a0,s0` just before it. RSD wakes the store up before the divide is done;
  the store issues, finds its operand not ready and goes to the replay queue (`MDPS`: 5916 replays of `0x1b34`, about
  4 per execution), where it waits for the divider (`ReplayQueue.sv`: "The divider completes independently. Delay
  consumers of its destination"). A predicted-dependent load waits only on the issue-queue bits of the older stores
  (`WakeupLogic.sv`: `storeBitVector & notIssued`); the store has left the issue queue, so the load issues, reads the
  old value and the replayed store flags the violation.
- Each violation refetches from the instruction after the store (RSD `REFETCH_NEXT`; MyCPU would refetch from the
  load, D-015) and costs about 68 cycles here (100489 cycles / 1478).
- MyCPU has 4 violations, for two reasons, each enough alone: a predicted-dependent load waits in the LSQ until every
  older store has its address (`MicroOp.mdpWait`, `Lsq.scala` `blockedByStore`), not on issue-queue bits; and a
  divide wakes its consumers only at its write-back (`Core.scala`: no complex-pipe wakeup for `isDivOp`, D-019), so the
  store does not issue early.
- So the gap is RSD's scheduler (divide consumers through the replay queue; the dependence released at the store's
  issue), not the predictor or the recovery path, and it does not depend on the layout (+10.2 % at MyCPU's alignment).
  Copying it would mean releasing MyCPU's predicted-dependent loads at the store's issue (issue-queue store bits as
  RSD) and waking a divide's consumers early with a replay.

## slre: layout, RAS restore, and more RSD mispredicts

- slre is recursive; RSD's 4-entry RAS at decode is not restored on a mispredict, MyCPU's is (D-012, D-027: the one
  intended predictor difference). RSD with `BPW-7-ras-restore.patch` (full RAS snapshot restored on an EX
  mispredict): 2272418 cycles at RSD's layout, 2636353 at MyCPU's alignment. Its closeness to MyCPU at RSD's layout
  (+0.7 %) compared two different layouts.
- Same addresses: MyCPU built with RSD's code addresses modulo 64 KiB (`LDSCRIPT=bench/coremark-mycpu/link-rsdlayout.ld
  scripts/build-embench-mycpu.sh slre`): 2155556 cycles, 41433 EX mispredicts, 21389 decode redirects. RSD+BPW-7 at
  its own layout: 2272418 cycles, 46548 / 34827. MyCPU +5.4 %, with the RAS restored on both.
- PHT traces at those same addresses (`scripts/pht-trace-mispredicts.py`, MyCPU
  `comparison/raw/pht-trace/mycpu-slre-rsdlayout.log.gz`, RSD `rsd-bpw7-slre.log.gz`): 47486 vs 42066 EX mispredicts.
  The largest difference is the `ret` at `bar+200`: RSD 1131 mispredicts of 12433, MyCPU 0 of 12435; also
  `memcmp+12` (157 vs 0), `bar+336` (144 vs 0), `match_op+104` (a `ret`, 111 vs 0), and 100 to 600 more on many
  conditional branches in `bar`, `foo`, `match_op`. Not traced further yet.

## Run-order effect in the MyCPU harness (open)

`EmbenchRunSpec` runs the benches one after another in one Verilator model (SharedSim). Every predictor, cache and
memory-timing state is reset between benches, but main memory outside the ELF segments (stack, heap) keeps the previous
bench's data. slre run first: 2268117 cycles; run after nsichneu (the `ipc.csv` row): 2256252 (-0.5 %). ud gives the
same count either way. RSD starts every bench from its zero-padded image.
