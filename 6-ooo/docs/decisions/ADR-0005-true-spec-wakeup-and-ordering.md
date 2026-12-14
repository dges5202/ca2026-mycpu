# ADR-0005: True speculative load wakeup, one-cycle squash window, and ordering-violation recovery

- Status: Accepted ([D-078](../../decision.md), [D-015](../../decision.md), [D-077](../../decision.md));
  supersedes the timing and replay mechanics of [ADR-0004](ADR-0004-load-wakeup-replay.md)
- Wakeup timing, squash window and replay superseded by
  [ADR-0006](ADR-0006-backend-stages-valid-bit-replay.md) (D-087); the LQ, ordering-violation and
  dependence-predictor parts still hold
- Date: 2026-12-13
- Milestone: M4 (fix) / M5

## Context

ADR-0004 set the speculative ready bit at issue+1, the same cycle as the real load writeback, and
cancelled it in the same cycle on a miss. No dependent was ever woken early, so the scheme bought no
latency. Its replay path, however, ran on spurious misses (a load held behind an unknown store, or a
lost LQ arbitration) and broke stores: it cleared `addrValid` on younger stores that were never
re-issued, age-flushed mul/div ops that were not in the replay set, and its history stopped
recording after `replayEntries` issues. Full co-sim dropped to 44/48 (`sw`, `sh`, `ld_st`, `sb`).

M5 also needs loads to run ahead of unknown older stores, which means ordering violations and the
D-015 recovery (re-execute from the violating load).

## Decision

**Speculative wakeup (D-078).**

- A tracked load (port 0 first, not predicted-dependent) issued at cycle *t* sets its `prd` ready
  through `specSet` in the issue cycle, so dependents can issue at *t+1*.
- The PRF forwards write port 2 (load) to same-cycle reads (`bypassWrites = Seq(2)`). The LQ start
  no longer looks at `flushTag`, so `loadResp` does not depend on this cycle's flush (avoids a
  combinational loop through the bypass).
- Hit = `loadResp` for that tag at *t+1*. Otherwise the miss is registered (`missPulse` at *t+2*).

**Squash window.** At *t+2* the IQ issues nothing and the LQ starts nothing (`issueBlock`,
`holdStart`, both register-driven). Uops that may have used a wrong value are therefore exactly
those issued at *t+1* that are younger than the load. `ReplayQueue` keeps the previous cycle's
issues and exposes them as `suspects`; for each suspect at *t+2* the core:

- re-busies the ROB entry and clears the PRF ready bit of its `prd` (and the load's `prd`);
- cancels it if it is a staged store (`Lsq.specKill`), resets it if it is a load (`replayReset`),
  kills it in the mul/div unit by exact tag (`killTag`);
- re-enqueues it into the IQ (drain FIFO, `renameWidth` per cycle, dispatch stalls while busy).

A suspect branch that mispredicted already redirected fetch, so its replayed copy carries the
resolved direction/target as its prediction. Flushes drop suspects and drain entries that are
younger than the flush tag; a flush that kills the missed load cancels the whole replay.

**Stores apply one cycle after issue.** `storeExec` goes into a stage register and updates the SQ on
the next cycle (unless flushed or cancelled). The store's ROB completion comes from that apply, so a
violating load can never commit before its violation is reported.

**Load queue.** Entries are allocated at dispatch and kept until commit (`done` after the data
returns), so ordering checks can see loads that already finished. A read in flight whose load was
flushed is marked dead and its response dropped (fixes reuse of the LQ slot with stale data).

**Ordering violation (D-015).** When a store applies, any younger LQ entry with data
(`done`, or responding this cycle) whose bytes overlap is a violation; the oldest one is reported.
The core registers it and, the next cycle, flushes from the load itself (`flushTag = load.robTag - 1`),
restores that load's `ghSnap` / `rasSnap`, and re-fetches from its PC. An older mispredict, trap, or
`mret` in that cycle takes priority (it kills the load).

**Dependence predictor (RSD `MemoryDependencyPredictor`).** `mdpEntries` (1024) sticky bits indexed by
`PC[11:2]`, set when a violation is registered, cleared only by reset, read at dispatch into
`MicroOp.mdpWait`. A predicted load waits in the LQ until every older store has an address (RSD makes
it wait in the IQ for older stores to issue; same effect for our 1-cycle AGU). Predicted loads are not
tracked for speculative wakeup.

## Consequences

- Load-to-use latency drops by one cycle on a hit (dependent load chains issue back to back).
- `replayCountLoadMiss` counts squashed suspects; `violationCount` counts violation recoveries.
- `Rob` has two more completion ports (store apply). `MulUnit` / `Divider` gain `killTag`; `IssueQueue`
  gains `issueBlock`; `Lsq` gains `loadEnq`, `storeDone`, `specKill`, `holdStart`, `replayReset`,
  `violation` and loses `flushKeepSq`.
- `replayEntries` (20, RSD-matched) is now drain capacity; the window itself is at most 2 uops per miss.

## Alternatives considered

1. Keep issue+1 timing and only fix the replay bugs (no latency gain).
2. Disable replay until the D$ exists.
3. Store sets instead of the RSD sticky-bit table (spec lists it as optional).
