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
- **Known difference:** the picker goes by entry number, so it matters which entry a uop gets. RSD takes entries from a
  free list in the order they were released (`IssueQueue.sv`, `MultiWidthFreeList`); ours takes the lowest free ones.
  Not changed here: it is allocation, not select.
  Probe on ten tests (not committed, releases without RSD's delays): 7926 cycles after 00d, 9246 after 00e, 9499 after
  00e with a first-in, first-out free list. `xor` gets faster (619 to 517), `ld_st` slower (3853 to 4269). The order of
  entries is therefore not what costs the cycles in these tests; the split into halves is. It does matter in single cases:
  the `par` kernel of the latency probe (`docs/02`) takes 35 cycles, and 16 with that free list.

## Alternatives considered

1. CSR on an int lane, as before. Simpler, but the latency and the pipe differ from RSD.
2. A separate PRF write port for CSR results instead of `respHold`. One more port for a rare event.
