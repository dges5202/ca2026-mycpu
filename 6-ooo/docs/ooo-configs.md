# Configurations

Required by the spec: every configuration's parameters, what cannot be matched and why, and the committed choice of the best configuration.
Source of the values: `CoreConfig.named` in `src/main/scala/ooo/config/CoreConfig.scala`. Build one with `CONFIG=<name> scripts/build-bench-sim.sh <dir>`.

Every configuration in the first table has to pass every test of the spec's Verification section, so only what is needed is listed there.

## Parameters

| Parameter | RSD v1.2.0 (FP off) | `RsdMatched` | `Tage` | `CrossLine` | `Window` | `Width4` |
|---|---|---|---|---|---|---|
| Fetch, decode, rename, dispatch width | 2 | 2 | = | = | = | **4** |
| Commit width | 2 | 2 | = | = | = | **4** |
| Lines a fetch may span | 1 | 1 | = | **2** | = | **2** |
| Issue pipes: int / complex / load / store | 2 / 1 / 1 / 1 | 2 / 1 / 1 / 1 | = | = | = | **3** / 1 / 1 / 1 (int 4 in `TageWidth4Alu4`) |
| Reorder buffer | 64 | 64 | = | = | **128** | = |
| Issue queue | 16 | 16 | = | = | **32** | = |
| Flushed IQ entries returned per cycle | 2 | 2 | = | = | 2, or **4** in `WindowRet4` | = |
| Load queue / store queue | 16 / 16 | 16 / 16 | = | = | **32 / 32** | = |
| Physical registers | 64 | 64 | = | = | **128** | = |
| Replay queue | 20 | 20 | = | = | = | = |
| Direction predictor | gshare | gshare | **TAGE** | = | = | = |
| Its tables | 2048 x 2 bit | 2048 x 2 bit | **512 x 2 + 128 x 12 + 64 x 12 + 64 x 12 bit** | = | = | = |
| Its storage | 4096 bit | 4096 bit | 4096 bit | = | = | = |
| Global history | 10 | 10 | **44** (tables use 0 / 5 / 15 / 44) | = | = | = |
| BTB | 1024, 4-bit tag | 1024, 4-bit tag | = | = | = | = |
| Return-address stack | 4 | 4 | = | = | = | = |
| Memory dependence table | 1024 | 1024 | = | = | = | = |
| I$ and D$ | 4 KiB, 2-way, 8-byte line | the same | = | = | = | = |
| D$ MSHRs | 2 | 2 | = | = | = | = |
| Multiplier / divider | 3 stages / early termination | the same | = | = | = | = |

`=` means as `RsdMatched`. Front-end depth is fixed in the RTL at RSD's stages; it is not a parameter yet, although the spec lists it as one.

All four of the spec's changes are measured on CoreMark. Which combination is the best configuration, and which ones are candidates, is not decided.

Also measured on CoreMark, not decided whether they are candidates: `TageTag8` (8-bit tags, 4352 bit, so not the same storage as gshare) and
`TageCrossLine` (both changes), `TageCrossWindow` and `TageCrossWindowRet4` (all three), `TageWidth4`, `TageWidth4Alu4` and `TageWidth4Window` (with the width), `TageNoGate` (`Tage`, and a jump that hits the BTB is always predicted taken).

## What does not match RSD, and why

Full comparison, row by row: [`02-rsd-matched-params.md`](02-rsd-matched-params.md).

| Item | RSD | `RsdMatched` | Why |
|---|---|---|---|
| Issue queue wakeup | dependency matrix | tag comparison | [D-009](../decision.md); same wakeup timing |
| Return-address stack after a mispredict | not restored | restored from a snapshot | [D-012](../decision.md); the spec requires it |
| Memory ordering violation | refetch after the store, when the store commits | refetch from the load, the next cycle | [D-015](../decision.md), [ADR-0005](decisions/ADR-0005-true-spec-wakeup-and-ordering.md) |
| Load that misses | replayed itself, waits on its MSHR | waits in the load queue; only its dependents are replayed | [ADR-0006](decisions/ADR-0006-backend-stages-valid-bit-replay.md); same miss latency (21 cycles) |
| Load predicted to depend on a store | stays in the issue queue until older stores have issued | issues, then waits in the load queue | [D-106](../decision.md): RSD's rule is an M7 candidate |

## Mechanisms the spec asks to state

- **Replay:** only instructions that read invalid data are issued again. Their own result is invalid too, so dependents of dependents are covered.
  The spec describes RSD as squashing everything issued after the load; RSD v1.2.0's source replays only uops with an invalid operand
  ([D-087](../decision.md)), and this core follows the source. Replays are counted in total, **not yet by cause**.
- **Fetch:** a fetch may span 1 line in `RsdMatched` and 2 in `CrossLine`; 1.77 and 1.86 instructions per fetch cycle on CoreMark.
- **Recovery:** reorder-buffer walk, 2 instructions per cycle, no checkpoints ([D-008](../decision.md)). Global history and return-address stack come back from
  the snapshot that the branch carries.
- **Execution at the head of the reorder buffer only:** CSR instructions, `mret`, `wfi`, `fence.i`, and loads from the UART, CLINT and SimCtrl
  ([D-092](../decision.md)). Stores to them leave the store queue in order after they commit.

## Choice of the best configuration

**Not chosen yet.** Rule (spec, D-103, D-105): the highest CoreMark IPC, mean of the three layouts of D-108; a tie goes to the first name in ASCII order.
The choice is written here and committed before Dhrystone or Embench run for IPC.

| Configuration | mean CoreMark IPC |
|---|---|
| `RsdMatched` | 0.9673 |
| `Tage` | 1.1102 |
| `CrossLine` | 0.9628 |
| `Window` | 0.8537 |
| `WindowRet4` | 0.9597 |
| `Width4` | 0.9589 |
| `TageWidth4` | 1.2130 |
| `TageWidth4Alu4` | 1.2234 |
| `TageWidth4Window` | 1.2019 |
| `CrossLineSlot` | 0.9706 |
| `Width4Slot` | 1.0029 |
| `Width4Train` | 0.9592 |
| `Width4SlotTrain` | 0.9858 |
| `TageWidth4Slot` | 1.2113 |
| `TageWidth4Alu4Slot` | 1.2429 |

Dhrystone and `ud` have already been run on every configuration built so far except `TageTag8` and `CrossLineSlot`, only to compare their commits with Spike. Their cycle counts were not looked at
and play no part in the choice.
