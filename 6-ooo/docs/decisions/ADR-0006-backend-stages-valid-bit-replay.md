# ADR-0006: Back-end stages, wakeup by known latency, and replay of uops with invalid operands

- Status: Accepted ([D-016](../../decision.md), [D-019](../../decision.md), [D-020](../../decision.md),
  [D-079](../../decision.md), [D-087](../../decision.md)); supersedes the wakeup timing, squash window and
  replay of [ADR-0005](ADR-0005-true-spec-wakeup-and-ordering.md) (its LQ, ordering-violation and
  dependence-predictor parts stay) and the squash-all scheme of [ADR-0004](ADR-0004-load-wakeup-replay.md)
- Date: 2026-12-14
- Milestone: M4 rework (PROGRESS item 00, slices 00a and 00b)

## Context

Until `32c7560`, select, register read, execute and writeback were one combinational cycle. D-079 asks for
RSD's stages first, because wakeup, bypass, replay and flush timing all depend on the pipeline length.

ADR-0005's replay squashed every uop issued after a missed load (D-011). D-011 was chosen as "what RSD does".
The RSD v1.2.0 source does something else: each result carries a valid bit, a uop whose operand is invalid
produces an invalid result, and only those uops are recorded in the replay queue
(`IntegerRegisterWriteStage.sv`: `intRecordEntry = update && !regValid`; the complex and memory pipes do the
same). The student chose to follow the source (D-087).

## Decision

**Stages (select in cycle t).**

| Cycle | int | memory | complex (mul) | RSD |
|---|---|---|---|---|
| t | SC select | SC | SC | `ScheduleStage` |
| t+1 | IS | IS | IS | `*IssueStage` |
| t+2 | RR | RR | RR | `*RegisterReadStage` |
| t+3 | EX | EX (address) | EX1 | `*ExecutionStage` |
| t+4 | WB, report mispredict | MT (LSQ read, SQ apply, order check) | EX2 | `MemoryTagAccessStage` |
| t+5 | recover (flush, redirect) | MA | EX3 | `RecoveryManager` PHASE_RECOVER_0 |
| t+6 | | WB, report violation | WB | `*RegisterWriteStage` |
| t+7 | | recover | | |

- The ROB entry completes in WB for every class. A divide starts in EX and writes back when it is done.
- A uop is held with its tag in every stage register and dropped when a flush is older than it.
- CSR access and `mret` act in EX. They are selected only at the ROB head, so nothing older can flush them.

**Wakeup (D-019).** A producer wakes its dependents from its select, by latency. `WakeLatency` is the distance
from its select to the earliest select of a dependent.

| Producer | Distance | Operand comes from | RSD |
|---|---|---|---|
| int | 1 | EX result, captured in RR | `ISSUE_QUEUE_INT_LATENCY` = 1 |
| load (assumed hit) | 3 | MA | `ISSUE_QUEUE_MEM_LATENCY` = 3 |
| mul | 5 | PRF (no bypass from complex, D-020) | `ISSUE_QUEUE_COMPLEX_LATENCY` = 3 + 2 |
| divide, late load, load held by the dependence predictor | when the result is known | PRF | divider: on done |

**Bypass (D-020).** Four sources, read in RR: int EX, int WB, memory MA, memory WB.

**Valid bit and replay (D-087).**

- The PRF keeps `valid` per register: cleared at allocation, set by the first write. `ready` is only the
  scheduler's view and is not taken back on a miss. The bypass offers only real data.
- In RR each operand gets its value and `ok`. A uop with a bad operand does nothing in EX: no PRF write, no LSQ
  or mul / div request, no mispredict report, no completion. Its own register therefore stays invalid, which
  carries the miss to dependents of dependents.
- One cycle after EX (the same cycle for every class) such uops are recorded in `ReplayQueue`, one entry per
  cycle group, with the number of cycles since the previous group (at most 5, the longest wakeup latency).
- The queue issues groups in order, straight into IS, with priority over the IQ. A group keeps its distance to
  the previous one, and the head waits while one of its sources belongs to a load that is still waiting for data.
- Uops do not go back into the IQ. The IQ may be full of their own dependents, and then neither could move.
  ADR-0005's scheme had that deadlock.
- `almostFull` stops the IQ at 16 of 20 groups, because four more groups can be in IS, RR, EX and record.

## Differences from RSD

- A missed load stays in our LQ and completes by itself, so only its dependents use the replay queue. RSD also
  replays the load, and waits on its MSHR. To be looked at again with the D$ (M5). The wait itself follows what
  RSD does for dependents of a running divide.
- RSD starts one recovery at a time (`unableToStartRecovery`). Ours can take an older flush during a ROB walk
  (`Rob`, RobSpec).
- The two issue ports still carry every class. Dedicated ports are slice 00c. Until then a second load selected
  in the same cycle is not woken early.

## Consequences

- Removed: `Rob.rebusy`, PRF `specSet` / `forceClear`, `Lsq.specKill` / `holdStart` / `replayReset`, `killTag` of
  `MulUnit` and `Divider`, and the replay path through the IQ enqueue ports. Dispatch no longer stalls on a replay.
- Independent uops issued after a missed load complete normally.
- IPC on the small tests is lower than at `32c7560`, as D-079 expects: that pipeline was shorter than RSD's.
  Cycles summed over the 48 co-sim tests (13705 commits): 11810 at `32c7560`, 24835 after 00a, 21183 after 00b.
  The predictor is not trained yet (D-073), so recovery cost dominates. Probe on five tests: `beq` has 30
  mispredicts in both versions and costs 268 more cycles, about 9 each; 5 fit the later recovery, the rest fits a
  longer ROB walk over the extra wrong-path uops (inferred, not measured separately). `ld_st` has 193 ordering
  violations in both versions, about 13 more cycles each. Not yet compared with RSD on the same probe (item 00).
- `replayCountLoadMiss` counts uops recorded for replay; one uop can be counted more than once.

## Alternatives considered

1. Keep squash-all (D-011) with a window widened to the new depth. Allowed by the spec, but not what RSD does, and
   the window now covers several cycles of unrelated uops.
2. Return replayed uops to the IQ. Can deadlock, see above.
