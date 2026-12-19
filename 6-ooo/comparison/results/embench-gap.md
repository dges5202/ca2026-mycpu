# Embench gaps over 5 % after D-098 (ud, slre, nsichneu)

Same binaries on both cores (D-097). MyCPU `RsdMatched` with D-098 (PHT gate and the two history flags); RSD v1.2.0
freeze. Cycles are the timed region (`perf: Cycles`), from `ipc.csv`.

| bench | MyCPU cycles | RSD cycles | MyCPU vs RSD IPC | cause |
|-------|-------------:|-----------:|-----------------:|-------|
| ud | 816441 | 916930 | +12.3 % | RSD memory-order violations (replayed store releases the predicted-dependent load) |
| slre | 2256252 | 2614737 | +15.9 % | RAS restore (D-012 / D-027, intentional) |
| nsichneu | 13054702 | 15043762 | +15.2 % | (see below) |

Whole-run event counts. MyCPU: `EmbenchRunSpec` prints `whole-sim: br_miss(exec) br@decode I$miss violations`
(`CoreSystem` outputs `brMissExec`, `brMissDecode`, `icMiss`, `violationCount`). RSD: the counters at the end of
`verilator.log`.

| bench | core | br miss (EX) | br@decode | I$ miss | violations |
|-------|------|-------------:|----------:|--------:|-----------:|
| ud | MyCPU | 252 | 91 | 578 | 4 |
| ud | RSD | 242 | | | 1479 |
| slre | MyCPU | 48986 | 24797 | 5388 | 7 |
| slre | RSD | 70881 | 56054 | 9960 | |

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
  issue), not the predictor or the recovery path. Copying it would mean releasing MyCPU's predicted-dependent loads at
  the store's issue (issue-queue store bits as RSD) and waking a divide's consumers early with a replay.

## slre: RAS restore

- The extra RSD mispredicts include many `ret`s (`bar+0xc8` / `0x1868`: 6634 of 12433 mispredicted; RSD PHT trace,
  `comparison/raw/pht-trace/rsd-slre.log.gz`). slre is recursive; RSD's 4-entry RAS at decode is not restored on a
  mispredict, MyCPU's is (D-012, D-027: the one intended predictor difference).
- RSD with `BPW-7-ras-restore.patch` (full RAS snapshot restored on an EX mispredict, as MyCPU) on the same binary:
  slre 2272418 cycles, IPC 1.0687. MyCPU 2256252 is **+0.7 %**. So the whole slre gap is the RAS restore.
- The same RSD+BPW-7 on the other benches (raw: `comparison/raw/rsd-embench-mycpu-src-bpw7/`): only sglib-combined
  (+9.8 % -> +7.1 %), qrduino (+9.4 % -> +8.9 %) and aha-mont64 (-4.0 % -> -4.6 %) move; ud, nsichneu, nettle-aes,
  crc32 do not. Geo-mean over the 13 benches: +4.80 % against RSD, +3.41 % against RSD+BPW-7.

## Run-order effect in the MyCPU harness (open)

`EmbenchRunSpec` runs the benches one after another in one Verilator model (SharedSim). Every predictor, cache and
memory-timing state is reset between benches, but main memory outside the ELF segments (stack, heap) keeps the previous
bench's data. slre run first: 2268117 cycles; run after nsichneu (the `ipc.csv` row): 2256252 (-0.5 %). ud gives the
same count either way. RSD starts every bench from its zero-padded image.

## nsichneu

(pending: MyCPU whole-run counters)
