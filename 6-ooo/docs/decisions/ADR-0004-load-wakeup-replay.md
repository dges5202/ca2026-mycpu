# ADR-0004: Speculative load wakeup + squash-all-issued-after replay

- Status: Accepted ([D-011](../../decision.md), [D-064](../../decision.md))
- Superseded by [ADR-0005](ADR-0005-true-spec-wakeup-and-ordering.md) (timing) and
  [ADR-0006](ADR-0006-backend-stages-valid-bit-replay.md) (replay scheme, D-087)
- Date: 2026-12-13
- Milestone: M4

## Context

M4 requires speculative wakeup of load dependents and a stated replay scheme with
per-cause counters. IdealDMem has no cache misses, so D-064 adds a controllable
read-latency model for tests. Replay policy was already chosen in D-011
(RSD-style: squash everything issued after the load).

## Decision

- **Assumed hit latency:** 1 cycle after load issue (matches IdealDMem + registered
  LQ → `loadResp` when `readLatencyCycles = 0`).
- **Speculative wakeup:** set PRF `ready` for the load’s `prd` at issue+1, without
  waiting for `loadResp`.
- **Miss:** at the assumed-hit cycle, if that load has no `loadResp`, treat as miss.
  IdealDMem `readLatencyCycles > 0` delays the read so this fires in tests; default
  `0` keeps the hit path and co-sim timing.
- **Replay (D-011):** on miss, squash everything **issued after** the load:
  - `flushTag = load.robTag` into IQ / LSQ (LQ only) / mul / div — **not** ROB rename
    walk and **not** frontend redirect.
  - `ReplayQueue` (`replayEntries = 20`) re-enqueues those `MicroOp`s into the IQ.
  - ROB `rebusy` for replayed tags that already completed.
  - Clear speculative ready for the load `prd` until real WB.
- **Counter:** `replayCountLoadMiss` increments by the number of uops replayed.

## Consequences

- Issue classes (RSD-matched): 2 int, 1 complex, 1 load, 1 store — documented in
  `docs/09-module-spec.md`; load/store still share the two AGU issue ports today.
- Default Core keeps `readLatencyCycles = 0` so existing co-sim stays green.
- Store-order violation replay (D-015) remains a separate path.

## Alternatives considered

1. Selective replay of dependents only (D-011 option a; not chosen).
2. Defer wakeup until real D$/MSHR (D-064 option b; not chosen).
