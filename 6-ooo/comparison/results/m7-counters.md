# Cycle accounting and event counters

Date: 2026-12-20. Whole runs, from reset to the program's exit, pad 0 of CoreMark. MyCPU: `ooo.csr.CoreEvents`, printed by `bench-sim`; a program can read the same events through
`mhpmcounter3` to `mhpmcounter31` ([D-116](../../decision.md)). RSD: its own `PerformanceCounter`, printed at the end of the simulation.

**A partition by priority, not a causal breakdown** (order: [D-111](../../decision.md)). A cycle in which an instruction commits raises no partition event; every other cycle raises exactly one. So
cycles - cycles with a commit = the sum of the partition, checked to the cycle by `CounterSpec` (through the CSRs) and by the harness on every run.

How it is counted: the `mhpmevent` field is widened from T3's 4 bits to 5 and 29 counters exist instead of 8, so one run gives every event (the spec's first way).

## CoreMark

| | RSD | `RsdMatched` | `TageWidth4Alu4Slot` |
|---|---:|---:|---:|
| Instructions | 325763 | 325173 | 325217 |
| Cycles | 381483 | 351906 | 277092 |
| Cycles with at least one commit | n/a | 191654 (54.5 %) | 135934 (49.1 %) |
| of those, below full width | n/a | 58135 (16.5 %) | 94284 (34.0 %) |
| *Partition:* serialization or trap | n/a | 556 (0.2 %) | 484 (0.2 %) |
| *Partition:* front end empty (reorder buffer empty) | n/a | 52535 (14.9 %) | 35323 (12.7 %) |
| *Partition:* reorder buffer full | n/a | 1 (0.0 %) | 134 (0.0 %) |
| *Partition:* issue queue full | n/a | 4504 (1.3 %) | 26340 (9.5 %) |
| *Partition:* load or store queue full | n/a | 766 (0.2 %) | 2200 (0.8 %) |
| *Partition:* head waits on a D$ miss | n/a | 1225 (0.3 %) | 1262 (0.5 %) |
| *Partition:* head waits on a device | n/a | 0 (0.0 %) | 0 (0.0 %) |
| *Partition:* head executes | n/a | 95533 (27.1 %) | 73179 (26.4 %) |
| *Partition:* other | n/a | 5132 (1.5 %) | 2236 (0.8 %) |
| Replays: operand from a load that missed the D$ | n/a | 771 | 819 |
| Replays: from a load that hit but got no data in time | n/a | 104 | 382 |
| Replays: from an instruction that was replayed itself | n/a | 121 | 425 |
| Replays: `fence.i` waiting for the cache flush | n/a | 0 | 0 |
| Conditional-branch mispredictions (per 1000 instructions) | n/a | 6342 (19.50) | 3830 (11.78) |
| BTB mispredictions (per 1000) | n/a | 1189 (3.66) | 2127 (6.54) |
| RAS mispredictions (per 1000) | n/a | 5 (0.02) | 5 (0.02) |
| I$ misses (per 1000) | 3344 (10.27) | 2867 (8.82) | 2734 (8.41) |
| D$ misses, loads and stores (per 1000) | 478 (1.47) | 431 (1.33) | 431 (1.33) |
| Cycles with all MSHRs busy | n/a | 247 | 402 |
| Ordering violations | 8 | 9 | 7 |
| Loads served by store-to-load forwarding | n/a | 1276 | 1973 |

RSD also counts 7394 mispredictions found at execute and 4743 redirects at decode, wrong path included, without telling the predictor that caused them.

## Dhrystone

| | RSD | `RsdMatched` | `TageWidth4Alu4Slot` |
|---|---:|---:|---:|
| Instructions | 1181061 | 1119331 | 1119377 |
| Cycles | 929534 | 827914 | 552370 |
| Cycles with at least one commit | n/a | 634958 (76.7 %) | 399278 (72.3 %) |
| of those, below full width | n/a | 150585 (18.2 %) | 194921 (35.3 %) |
| *Partition:* serialization or trap | n/a | 552 (0.1 %) | 536 (0.1 %) |
| *Partition:* front end empty (reorder buffer empty) | n/a | 45123 (5.5 %) | 15772 (2.9 %) |
| *Partition:* reorder buffer full | n/a | 0 (0.0 %) | 0 (0.0 %) |
| *Partition:* issue queue full | n/a | 1049 (0.1 %) | 10954 (2.0 %) |
| *Partition:* load or store queue full | n/a | 9305 (1.1 %) | 33976 (6.2 %) |
| *Partition:* head waits on a D$ miss | n/a | 909 (0.1 %) | 980 (0.2 %) |
| *Partition:* head waits on a device | n/a | 0 (0.0 %) | 0 (0.0 %) |
| *Partition:* head executes | n/a | 131696 (15.9 %) | 90698 (16.4 %) |
| *Partition:* other | n/a | 4322 (0.5 %) | 176 (0.0 %) |
| Replays: operand from a load that missed the D$ | n/a | 362 | 471 |
| Replays: from a load that hit but got no data in time | n/a | 105 | 1082 |
| Replays: from an instruction that was replayed itself | n/a | 79 | 157 |
| Replays: `fence.i` waiting for the cache flush | n/a | 0 | 0 |
| Conditional-branch mispredictions (per 1000 instructions) | n/a | 4427 (3.96) | 306 (0.27) |
| BTB mispredictions (per 1000) | n/a | 12564 (11.22) | 12398 (11.08) |
| RAS mispredictions (per 1000) | n/a | 16 (0.01) | 16 (0.01) |
| I$ misses (per 1000) | 804 (0.68) | 846 (0.76) | 816 (0.73) |
| D$ misses, loads and stores (per 1000) | 2577 (2.18) | 1490 (1.33) | 1490 (1.33) |
| Cycles with all MSHRs busy | n/a | 267 | 465 |
| Ordering violations | 0 | 4 | 8 |
| Loads served by store-to-load forwarding | n/a | 3771 | 7061 |

RSD also counts 7291 mispredictions found at execute and 18023 redirects at decode, wrong path included, without telling the predictor that caused them.

## Definitions

- **Replays** count each time an instruction goes to the replay queue, by why its operand was invalid; with two causes the first in the table counts. "Replayed itself" includes a producer that faults:
  both are flushed then.
- **Mispredictions** are of committed instructions. Conditional: execute found the other direction. BTB: decode corrected the prediction (target, or a false hit), or an indirect jump that is not a return went
  elsewhere. RAS: a return that execute had to correct.
- **Head waits on a device** is always 0: a load from a device runs alone, serialized (D-092), and "serialization" comes first in the order.
- **n/a for RSD:** RSD v1.2.0 has seven counters (I$ misses, D$ load and store misses, mispredictions, those found at decode, failed forwarding, dependence mispredictions). It counts failed forwarding, not
  served loads, and has nothing per cycle, so no partition. Its ordering violations are its "memory dependency prediction misses".

## Rerun

`scripts/bench-run.sh <bench-sim> <ipc.csv> <events.csv>` runs all programs and writes the events of each timed region; it fails if any partition is not exact. This is the project's
version of Lab 3's `bench-run.sh` and of its BEN-04 check.
Result for `TageWidth4Alu4Slot`, all 19 programs: [`m7-events-best.csv`](m7-events-best.csv).

## Checks

On `RsdMatched` and `TageWidth4Alu4Slot`: all 19 programs (CoreMark at three layouts, Dhrystone, 15 Embench) take the same cycles in the timed region as before the counters, and the partition is exact in each;
49/49 co-simulation tests match Spike and RSD; the unit tests pass (3 are skipped on the 4-wide TAGE configuration, as their numbers are for gshare or 2 wide). A test needed the right cause for each replay:
it found that a misaligned load on the wrong path also leaves its dependents without data.
