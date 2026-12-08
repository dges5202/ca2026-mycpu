# ADR-0002: Misprediction rename recovery via ROB walk

- Status: Accepted (documents [D-008](../../decision.md))
- Date: 2026-12-09
- Milestone: M2

## Context

On branch mispredict (and later memory-order / exception flush), speculative rename state
must return to a consistent map. Options were listed in D-008:

1. **ROB walk** — walk younger ROB entries and undo rename / free-list / LSQ tails (RSD default:
   `RECOVERY_FROM_RRMT = FALSE`)
2. **Copy commit map** when the mispredicting branch reaches ROB head
3. **Per-branch rename checkpoints** — one-cycle restore (later IPC win candidate, BPW-10)

## Decision

**ROB walk first** (D-008). Checkpoints remain a future named-config improvement and need a new
decision entry before shipping.

Recovery also restores (already decided elsewhere):

- Global history snapshot carried on the `MicroOp` (RSD-matched gshare behavior)
- **Full RAS snapshot** ([D-012](../../decision.md) / [D-027](../../decision.md); intentional vs RSD)

## Consequences

- Mispredict penalty includes walk latency; measure and expose a hook (M2 exit criterion)
- `RecoveryManager` + ROB must expose undo stream to RenameMap / FreeList / LSQ
- Frontend stalls until walk completes (D-024 central stall / clear)

## Alternatives considered

- Checkpoint-only: faster, more area / free-list pressure — deferred
- Commit-map copy at head: simpler but serializes recovery behind older ROB drain
