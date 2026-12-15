# ADR-0008: Front-end stages NextPC, Fetch, PreDecode, Decode, Rename, Dispatch

- Status: Accepted ([D-016](../../decision.md), [D-024](../../decision.md), [D-079](../../decision.md) slice 00d)
- Date: 2026-12-15
- Milestone: M4 rework (PROGRESS item 00)

## Context

Prediction, decode, rename and the IQ write were one combinational cycle after the fetch buffer. RSD v1.2.0 has a
register between each of them.

## Decision

| Stage | Work | RSD |
|---|---|---|
| NP | next PC, I$ request | `NextPCStage` |
| IF | line buffer, BTB / gshare lookup, history shift | `FetchStage` |
| PD | instruction decode | `PreDecodeStage` |
| ID | jal target, return and false-hit check; RAS | `DecodeStage`, `DecodedBranchResolver` |
| RN | rename; allocate ROB, LQ, SQ and count the IQ slot; read the dependence predictor | `RenameStage` |
| DS | write the IQ | `DispatchStage` |
| SC | select, see [ADR-0006](ADR-0006-backend-stages-valid-bit-replay.md) | `ScheduleStage` |

- **Stall (D-024).** Only RN stalls: no free register, or no room in ROB, IQ, LQ or SQ, while it holds an
  instruction. Then NP to RN all hold. DS never stalls, so RN counts the group in DS as already in the IQ.
- **Recovery** (mispredict, violation, trap, `mret`) empties IF to RN and, by tag, DS. The target is requested in the
  recovery cycle itself, as in RSD. The front end refills while the ROB walk runs; only RN waits for it.
- **Decode correction.** ID registers it with its group, and it acts when the group leaves RN: IF, PD and ID are
  emptied and NP takes the target. It costs 3 cycles. An RN stall wins over it, as in RSD's `Controller`.
- **The corrected prediction travels with the uop** (RSD `brPredOut`). Before this slice the uop kept the old one, so
  every jal and return that decode had already fixed was reported again by execute as a mispredict.
- **Global history** shifts when the group leaves IF, once, however long it stalls. As in RSD, a decode correction does
  not restore it (D-027).

**Cycles.**

| Event | Cost |
|---|---|
| jal or return corrected in ID | target leaves RN 4 cycles after the jump instead of 1 |
| mispredicted branch | select of the branch to select of the target: 11 cycles (5 to the recovery, 6 back to SC), plus the wait until RN may go on: 10 cycles after the recovery (D-088, 6 more than without it), or later if the ROB walk takes longer |

## Differences from RSD

- A group that a decode correction clears does not touch the RAS. In RSD the group right behind it still updates the
  RAS. RAS recovery is our intended difference (D-012).
- **Serialized ops (D-090, done 2026-12-15).** As RSD's `RenameStageSerializer`: a CSR op, fence, fence.i,
  ecall, ebreak, `mret` or `wfi` waits in RN until the ROB is empty (a fence also until the SQ is empty); once it
  is renamed, RN waits until it has retired and the SQ is empty. Younger instructions wait in RN; nothing is
  fetched again (D-090's option text said "fetched again"; RSD's source does not, only `fence.i` refetches).
  Differences: RSD's decode sends the op alone; ours ends the fetch group at it (by opcode, in `Fetch`), with the
  same one group per cycle. RSD lets a serialized op that arrives just as the wait ends pass without a wait of
  its own; ours makes it wait. Latency probe `csr`: 18 cycles, RSD 21 (9 before).
- BTB, PHT and dependence predictor are still registers with combinational read. The dependence predictor is now read
  one stage before its use, so it can become a block RAM; BTB and PHT need their address from NP first (M9).

## Consequences

- Co-sim 48/48. Cycles summed over the 48 co-sim tests: 19531 after 00c, 21011 after 00d (IPC 0.70 to 0.65), as D-079 expects from a deeper front end. Tests with many taken branches lose about 12%; `jal` gains (51 to 42), because a corrected jump no longer recovers twice.

## Alternatives considered

1. Let bubbles collapse (each stage stalls on its own). Better under stalls, but not what RSD does, and D-024 asks for
   central control.
