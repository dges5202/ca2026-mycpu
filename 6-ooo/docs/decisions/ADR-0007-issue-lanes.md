# ADR-0007: One issue lane per execution pipe (2 int, 1 complex, 1 load, 1 store)

- Status: Accepted ([D-079](../../decision.md) slice 00c); replaces the port-0 routing of
  [ADR-0003](ADR-0003-complex-pipe.md) (D-060)
- Date: 2026-12-15
- Milestone: M4 rework (PROGRESS item 00)

## Context

All classes shared two issue ports, so at most two uops issued per cycle, and a ready `nop` could delay a multiply.
RSD v1.2.0 has five lanes: `ISSUE_WIDTH` = 2 int + 1 complex + 1 load + 1 store (`BasicTypes.sv`, `MicroArchConf.sv`).

## Decision

| Lane | Class | RSD |
|---|---|---|
| 0, 1 | ALU, branch, jump | int pipes |
| 2 | mul, div | complex pipe |
| 3 | load; CSR, `mret`, `wfi`, `fence` | memory lane 0 (`MemoryExecutionStage.sv`: CSR / FENCE / ENV only in lane 0) |
| 4 | store | memory lane 1 |

- `CoreConfig.issueWidth`, `complexLane`, `loadLane`, `storeLane` come from the `*IssueWidth` parameters. Int width
  is free; the other three must be 1 in `Core`, the same limit as RSD.
- The IQ stays unified (D-009). Each class has its own picker, lowest index first. The int picker is RSD's
  `InterleavedPicker` (slice 00e, D-023): lane 0 sees only the even IQ entries, lane 1 only the odd ones. Two ready
  int uops in entries of the same half do not issue together.
- `selectPolicy = "oldestFirst"` stops elaboration with a message: it is reserved for the student (D-086).
- A replay group keeps its lanes. A replay blocks all IQ issue in that cycle, as in RSD.
- **CSR results use the load pipe's stages and write port** (EX, MT, MA, WB; dependents 3 cycles after select). A
  younger load can be running at that time, because only the serialize op waits for the ROB head. `Lsq.respHold`
  stops the LSQ from returning a load while the CSR op is in MT. A memory read that ends in that cycle is dropped,
  and its load reads again. RSD has no such case: its load and CSR ops share the lane from issue on.

**Ports.**

| | Count | RSD |
|---|---|---|
| PRF read | 10 (2 per lane) + 2 for `commitTrace` | 10 (`REG_READ_NUM`) |
| PRF write | 5: int 2, load 1, mul 1, div 1 | 5 (`REG_WRITE_NUM`: int 2, complex 1, memory lanes 2) |
| PRF `wake` | 5: int 2, load hit 1, mul 1, load response 1 | |
| ROB complete | 6: int 2, load 1, mul 1, div 1, store 1 | |

## Consequences

- Up to 5 uops issue per cycle. Every load the predictor does not hold is woken early (before, only one of two).
- Only the int lanes have an ALU, and only the load lane has the CSR path, so the EX stage needs less muxing.
- Co-sim 48/48. Cycles summed over the 48 co-sim tests: 21183 after 00b, 19531 after 00c (IPC 0.65 to 0.70). `ld_st` gains most (4526 to 2921); `sb` loses (682 to 802), with 20 ordering violations instead of 11, since loads now get ahead of stores more often.

- Slice 00e: Co-sim 48/48. Cycles summed over the 48 co-sim tests: 21011 after 00d, 22773 after 00e (IPC 0.65 to 0.60). Largest losses: `xor` 483 to 619, `ld_st` 3121 to 3853, `and` 482 to 589.
- **Entry allocation (D-088).** The picker goes by entry number, so it matters which entry a uop gets. As in RSD
  (`IssueQueue.sv`, `MultiWidthFreeList`), entries come from a first-in, first-out free list:
  - an issued entry returns one cycle after its select, in lane order;
  - flushed entries return two per cycle, in index order, over the whole queue (8 cycles). Rename goes on 10 cycles
    after the recovery cycle, or after the ROB walk if that takes longer.
  - Before, uops took the lowest free entries: new uops were then picked before old ones, and 32 ALU ops that wait for
    one result took 35 cycles (`par` kernel, `docs/02`).
  - Differences: RSD resets the list to 0, 1, 2, ... after a recovery from commit (trap, `mret`); ours returns the
    entries in the same way as after a mispredict. RSD pops at RN, ours in DS, in the same order.
- FIFO free list: Co-sim 48/48. Cycles summed over the 48 co-sim tests: 22773 after 00e, 24162 with it (IPC 0.60 to 0.57). Tests with many mispredicts (untrained predictor, D-073) lose 10 to 17%; `xor` and `and` gain (619 to 550, 589 to 537).

## Alternatives considered

1. CSR on an int lane, as before. Simpler, but the latency and the pipe differ from RSD.
2. A separate PRF write port for CSR results instead of `respHold`. One more port for a rare event.
