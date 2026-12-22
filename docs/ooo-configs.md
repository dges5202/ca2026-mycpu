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

`=` means as `RsdMatched`. Front-end depth is `frontEndStages`, 5 in every configuration (NP, IF, PD, ID, RN, as RSD); each one more is an empty stage between IF and PD.

All measured configurations are in one table under [Choice of the best configuration](#choice-of-the-best-configuration).

## What does not match RSD, and why

Full comparison, row by row: [`02-rsd-matched-params.md`](../6-ooo/docs/02-rsd-matched-params.md).

| Item | RSD | `RsdMatched` | Why |
|---|---|---|---|
| Issue queue wakeup | dependency matrix | tag comparison | [D-009](../6-ooo/decision.md); same wakeup timing |
| Return-address stack after a mispredict | not restored | restored from a snapshot | [D-012](../6-ooo/decision.md); the spec requires it |
| Memory ordering violation | refetch after the store, when the store commits | refetch from the load, the next cycle | [D-015](../6-ooo/decision.md), [ADR-0005](../6-ooo/docs/decisions/ADR-0005-true-spec-wakeup-and-ordering.md) |
| Load that misses | replayed itself, waits on its MSHR | waits in the load queue; only its dependents are replayed | [ADR-0006](../6-ooo/docs/decisions/ADR-0006-backend-stages-valid-bit-replay.md); same miss latency (21 cycles) |
| Load predicted to depend on a store | stays in the issue queue until older stores have issued | issues, then waits in the load queue | [D-106](../6-ooo/decision.md): RSD's rule is an M7 candidate |

## Mechanisms the spec asks to state

- **Replay:** only instructions that read invalid data are issued again. Their own result is invalid too, so dependents of dependents are covered.
  The spec describes RSD as squashing everything issued after the load; RSD v1.2.0's source replays only uops with an invalid operand
  ([D-087](../6-ooo/decision.md)), and this core follows the source. Replays are counted by cause ([`m7-counters.md`](../6-ooo/comparison/results/m7-counters.md)).
- **Fetch:** a fetch may span 1 line in `RsdMatched` and 2 in `CrossLine` and all 4-wide configurations; 1.77, 1.86 and 3.1 instructions per fetch cycle on CoreMark.
- **Recovery:** reorder-buffer walk, as many instructions per cycle as the rename width (2 or 4), no checkpoints ([D-008](../6-ooo/decision.md)). Global history and return-address stack come back from
  the snapshot that the branch carries.
- **Execution at the head of the reorder buffer only:** CSR instructions, `mret`, `wfi`, `fence.i`, and loads from the UART, CLINT and SimCtrl
  ([D-092](../6-ooo/decision.md)). Stores to them leave the store queue in order after they commit.

## Choice of the best configuration

**Difference from the spec's rule (decided 2026-12-22, [D-132](../6-ooo/decision.md)).** The spec of 2026-12-22 takes the candidate with the highest CoreMark IPC, with no other criterion.
By that rule the best would be `TageWidth4Alu4SlotWindow` (1.2476; it keeps RsdMatched's caches, MSHRs and memory timing). It does not fit the xc7z020, and neither does `TageWidth4Alu4Slot` (1.2429, 55,524 LUTs). This project keeps `TageWidth3Alu3Slot` (1.1907) as
the best configuration ([D-119](../6-ooo/decision.md)): it is the largest design that can be built on the board, and the timing work of D-120 to D-125 is done on it. The choice was made after the area was known, so it does not follow the rule. For the improvement target
(1.10 times RSD) the report gives the three ratios for `TageWidth3Alu3Slot` and, next to them, for `TageWidth4Alu4SlotWindow`, the configuration that the rule selects.

**Best configuration since 2026-12-21: `TageWidth3Alu3Slot`** ([D-119](../6-ooo/decision.md)): `TageWidth4Alu4Slot` 3 wide from fetch to commit with 3 int ALUs, a trade-off for the xc7z020. Mean CoreMark IPC 1.1907; 45,461 LUTs and 35.6 MHz after place and route ([`m9-vivado.md`](../6-ooo/comparison/results/m9-vivado.md)).

**Chosen on 2026-12-20: `TageWidth4Alu4Slot`** ([D-115](../6-ooo/decision.md)): TAGE, a fetch spans 2 lines, 4 wide, 4 int ALUs, per-slot history, the window of `RsdMatched`. Mean CoreMark IPC 1.2429. It does not fit the xc7z020 (55,524 LUTs after synthesis) and stays as a comparison.
Committed before Dhrystone or Embench ran for IPC on any M7 configuration.

The larger window is not a candidate. With it (`TageWidth4Alu4SlotWindow`) the mean is 0.4 % higher, but two of three layouts are slower, so the difference is inside the layout noise, and it doubles
ROB, IQ, LSQ and registers. This was decided after its CoreMark result was seen.

Rule (spec, D-103, D-105): the highest CoreMark IPC, mean of the three layouts of D-108; a tie goes to the first name in ASCII order.
The choice is written here and committed before Dhrystone or Embench run for IPC.

All configurations measured so far (mean of the three layouts; the single values are in [`m7-coremark.csv`](../6-ooo/comparison/results/m7-coremark.csv)):

| Configuration | Predictor | Lines per fetch | Width | Int ALUs | Window | Per-slot history | CoreMark IPC | vs `RsdMatched` | vs RSD | 3 programs = Spike | 49 tests = Spike |
|---|---|---|---|---|---|---|---:|---:|---:|---|---|
| RSD v1.2.0 | gshare | 1 | 2 | 2 | - | - | 0.9267 | -4.2 % | | | |
| `RsdMatched` | gshare | 1 | 2 | 2 | - | - | 0.9674 | +0.0 % | +4.4 % | yes | yes |
| `Tage` | TAGE | 1 | 2 | 2 | - | - | 1.1102 | +14.8 % | +19.8 % | yes | yes |
| `CrossLine` | gshare | 2 | 2 | 2 | - | - | 0.9628 | -0.5 % | +3.9 % | yes | yes |
| `Window` | gshare | 1 | 2 | 2 | x2 | - | 0.8537 | -11.7 % | -7.9 % | yes | - |
| `WindowRet4` | gshare | 1 | 2 | 2 | x2, return 4 | - | 0.9597 | -0.8 % | +3.6 % | yes | yes |
| `Width4` | gshare | 2 | 4 | 3 | - | - | 0.9589 | -0.9 % | +3.5 % | yes | - |
| `TageTag8` | TAGE, 8-bit tags (4352 bit) | 1 | 2 | 2 | - | - | 1.1148 | +15.3 % | +20.3 % | - | - |
| `TageNoGate` | TAGE, jumps not gated | 1 | 2 | 2 | - | - | 1.1154 | +15.3 % | +20.4 % | yes | - |
| `TageCrossLine` | TAGE | 2 | 2 | 2 | - | - | 1.1240 | +16.2 % | +21.3 % | yes | - |
| `TageCrossWindow` | TAGE | 2 | 2 | 2 | x2 | - | 1.0198 | +5.4 % | +10.0 % | yes | - |
| `TageCrossWindowRet4` | TAGE | 2 | 2 | 2 | x2, return 4 | - | 1.1120 | +15.0 % | +20.0 % | yes | - |
| `TageWidth4` | TAGE | 2 | 4 | 3 | - | - | 1.2130 | +25.4 % | +30.9 % | yes | - |
| `TageWidth4Alu4` | TAGE | 2 | 4 | 4 | - | - | 1.2234 | +26.5 % | +32.0 % | yes | yes |
| `TageWidth4Window` | TAGE | 2 | 4 | 3 | x2, return 4 | - | 1.2019 | +24.3 % | +29.7 % | yes | - |
| `CrossLineSlot` | gshare | 2 | 2 | 2 | - | yes | 0.9706 | +0.3 % | +4.7 % | - | - |
| `Width4Slot` | gshare | 2 | 4 | 3 | - | yes | 1.0029 | +3.7 % | +8.2 % | yes | - |
| `Width4Train` | gshare, trains the current counter | 2 | 4 | 3 | - | - | 0.9592 | -0.8 % | +3.5 % | yes | - |
| `Width4SlotTrain` | gshare, trains the current counter | 2 | 4 | 3 | - | yes | 0.9858 | +1.9 % | +6.4 % | yes | - |
| `TageWidth4Slot` | TAGE | 2 | 4 | 3 | - | yes | 1.2113 | +25.2 % | +30.7 % | yes | - |
| `TageWidth4Alu4Slot` | TAGE | 2 | 4 | 4 | - | yes | 1.2429 | +28.5 % | +34.1 % | yes | yes |
| `TageWidth4Alu4SlotWindow` | TAGE | 2 | 4 | 4 | x2, return 4 | yes | **1.2476** | +29.0 % | +34.6 % | yes | - |

- Window: "x2" doubles ROB, IQ, LQ, SQ and registers (D-110); "return 4" also returns 4 flushed IQ entries a cycle, not 2.
- 3 programs = Spike: CoreMark (pad 644), Dhrystone and ud commit the same as Spike, instruction by instruction. 49 tests: riscv-tests and the project's own, against Spike and RSD.
- **Candidates:** the configurations without the larger window (D-115). The variants `TageTag8`, `TageNoGate` and `…Train` are below the chosen one, so they do not change the choice.
  The chosen configuration has to pass every verification step, as has every configuration that the final report lists.

Dhrystone and `ud` have already been run on every configuration built so far except `TageTag8` and `CrossLineSlot`, only to compare their commits with Spike. Their cycle counts were not looked at
and play no part in the choice.
