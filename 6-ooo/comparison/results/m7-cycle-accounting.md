# Cycle accounting on CoreMark

Date: 2026-12-19. Sum of the three layouts (pads 0, 644, 1280), whole runs, not only CoreMark's timed region.
Tool: `bench-sim <elf> +states=<file>`, then `scripts/cycle-partition.py`. The core gives raw conditions (`CycleState`); the script applies the priority.

**A priority-based partition, not a causal breakdown.** Every cycle without a commit is in exactly one category, and the sum equals the cycles minus the cycles
with a commit (the script asserts it). Still open: the priority (below), the counters behind `mhpmevent`, and RSD's side.

## Findings

- **The reorder buffer is almost never full** (0.0 % of cycles in every configuration). Doubling it cannot help CoreMark.
- **The issue queue is full about as often with 32 entries as with 16** on top of TAGE (7.2 % and 7.6 %). In 5.8 % of cycles it is full and no ready int
  instruction or load is left over, so its contents wait for operands: more entries fill with more waiting instructions. The free registers and the LSQ did
  limit a little (0.9 % and 1.2 % of cycles) and no longer do.
- **Recovery from flushes is the largest loss of rename slots:** 18.7 % in `RsdMatched`, 13.3 % in `TageCrossLine`. More than half of it is a group that already waits in RN
  while the ROB walk and the IQ return finish; it grows with the larger window (7.6 % to 8.7 %). I-17 (checkpoints) aims at this.
- **Issue:** in `TageCrossLine` an int instruction was ready but not selected in 14.5 % of cycles with both int lanes used (a third ALU could take it) and in 9.4 % with
  a lane idle (RSD's interleaved select: the instruction sits in the other lane's entries; I-10, reserved for the student, D-086).
- **Commit:** a third instruction could have committed in 35.8 % of cycles. As the ROB does not fill, committing earlier alone would not let more instructions in.

These say where slots are lost, not how much IPC a change would give back; each needs its own build.

## Priority

The spec asks for a stated priority. Its list puts "reorder buffer full" after the reasons at the head. **In that order the structure-full categories are almost always 0**,
because when a structure is full the head is always waiting for something. `window` asks for a full structure first. Both are given; the choice is the student's.

Cycles: RsdMatched 1049409, TageCrossLine 900864, WindowRet4 1055369, TageCrossWindowRet4 909205.

| Cycles, priority `window` | RsdMatched | TageCrossLine | WindowRet4 | TageCrossWindowRet4 |
|---|---:|---:|---:|---:|
| commits 2 | 400820 (38.2 %) | 411649 (45.7 %) | 401823 (38.1 %) | 411969 (45.3 %) |
| commits 1 | 172757 (16.5 %) | 151033 (16.8 %) | 170751 (16.2 %) | 150415 (16.5 %) |
| serialization or trap | 1690 (0.2 %) | 1418 (0.2 %) | 1697 (0.2 %) | 1419 (0.2 %) |
| front end empty: after a flush | 136433 (13.0 %) | 69780 (7.7 %) | 146122 (13.8 %) | 75752 (8.3 %) |
| front end empty: I$ miss | 15447 (1.5 %) | 15955 (1.8 %) | 15102 (1.4 %) | 15530 (1.7 %) |
| front end empty: other | 3156 (0.3 %) | 3552 (0.4 %) | 3055 (0.3 %) | 3299 (0.4 %) |
| reorder buffer full | 72 (0.0 %) | 96 (0.0 %) | 193 (0.0 %) | 31 (0.0 %) |
| issue queue full | 13154 (1.3 %) | 7955 (0.9 %) | 6783 (0.6 %) | 11623 (1.3 %) |
| load or store queue full | 2240 (0.2 %) | 1187 (0.1 %) | 301 (0.0 %) | 420 (0.0 %) |
| head waits on a D$ miss | 3769 (0.4 %) | 3528 (0.4 %) | 3774 (0.4 %) | 3401 (0.4 %) |
| head executes: divide | 2703 (0.3 %) | 1692 (0.2 %) | 3392 (0.3 %) | 2333 (0.3 %) |
| head executes: load, D$ hit | 96789 (9.2 %) | 80998 (9.0 %) | 103741 (9.8 %) | 78642 (8.6 %) |
| head executes: other | 185264 (17.7 %) | 142770 (15.8 %) | 183981 (17.4 %) | 145243 (16.0 %) |
| other | 15115 (1.4 %) | 9251 (1.0 %) | 14654 (1.4 %) | 9128 (1.0 %) |

| Rename slots | RsdMatched | TageCrossLine | WindowRet4 | TageCrossWindowRet4 |
|---|---:|---:|---:|---:|
| used | 1205535 (57.4 %) | 1134108 (62.9 %) | 1235230 (58.5 %) | 1159654 (63.8 %) |
| group not full | 162753 (7.8 %) | 85414 (4.7 %) | 168478 (8.0 %) | 89188 (4.9 %) |
| serialization or trap | 3836 (0.2 %) | 3198 (0.2 %) | 3876 (0.2 %) | 3202 (0.2 %) |
| mispredict etc.: RN has a group, undo not done | 221804 (10.6 %) | 137544 (7.6 %) | 248142 (11.8 %) | 157996 (8.7 %) |
| mispredict etc.: front end refills | 170050 (8.1 %) | 102760 (5.7 %) | 172732 (8.2 %) | 103182 (5.7 %) |
| reorder buffer full | 210 (0.0 %) | 254 (0.0 %) | 438 (0.0 %) | 74 (0.0 %) |
| no free physical register | 14834 (0.7 %) | 15870 (0.9 %) | 4 (0.0 %) | 98 (0.0 %) |
| issue queue full | 133568 (6.4 %) | 136304 (7.6 %) | 104064 (4.9 %) | 130084 (7.2 %) |
| load or store queue full | 12284 (0.6 %) | 18702 (1.0 %) | 1940 (0.1 %) | 7322 (0.4 %) |
| front end: I$ miss | 126206 (6.0 %) | 125404 (7.0 %) | 126516 (6.0 %) | 125276 (6.9 %) |
| front end: other bubble | 47738 (2.3 %) | 42170 (2.3 %) | 49318 (2.3 %) | 42334 (2.3 %) |

| Cycles in which it holds, whatever else does | RsdMatched | TageCrossLine | WindowRet4 | TageCrossWindowRet4 |
|---|---:|---:|---:|---:|
| robFull | 107 (0.0 %) | 130 (0.0 %) | 220 (0.0 %) | 41 (0.0 %) |
| iqFull | 67926 (6.5 %) | 68576 (7.6 %) | 52946 (5.0 %) | 65232 (7.2 %) |
| lqFull | 3990 (0.4 %) | 7782 (0.9 %) | 7 (0.0 %) | 2750 (0.3 %) |
| sqFull | 2242 (0.2 %) | 2447 (0.3 %) | 967 (0.1 %) | 925 (0.1 %) |
| noReg | 7574 (0.7 %) | 8157 (0.9 %) | 2 (0.0 %) | 49 (0.0 %) |
| issue queue full and nothing ready is left over | 58533 (5.6 %) | 52352 (5.8 %) | 42811 (4.1 %) | 53143 (5.8 %) |
| int ready, not selected: both lanes used | 108240 (10.3 %) | 130196 (14.5 %) | 113528 (10.8 %) | 136639 (15.0 %) |
| int ready, not selected: a lane idle | 89136 (8.5 %) | 84734 (9.4 %) | 98405 (9.3 %) | 97880 (10.8 %) |
| load ready, not selected | 39745 (3.8 %) | 47198 (5.2 %) | 41986 (4.0 %) | 49331 (5.4 %) |
| a third instruction could commit | 295078 (28.1 %) | 322718 (35.8 %) | 303136 (28.7 %) | 330449 (36.3 %) |

### Priority `head` (the spec's list order, with serialization first)

| Cycles, priority `head` | RsdMatched | TageCrossLine | WindowRet4 | TageCrossWindowRet4 |
|---|---:|---:|---:|---:|
| commits 2 | 400820 (38.2 %) | 411649 (45.7 %) | 401823 (38.1 %) | 411969 (45.3 %) |
| commits 1 | 172757 (16.5 %) | 151033 (16.8 %) | 170751 (16.2 %) | 150415 (16.5 %) |
| serialization or trap | 1690 (0.2 %) | 1418 (0.2 %) | 1697 (0.2 %) | 1419 (0.2 %) |
| front end empty: after a flush | 136433 (13.0 %) | 69780 (7.7 %) | 146122 (13.8 %) | 75752 (8.3 %) |
| front end empty: I$ miss | 15447 (1.5 %) | 15955 (1.8 %) | 15102 (1.4 %) | 15530 (1.7 %) |
| front end empty: other | 3156 (0.3 %) | 3552 (0.4 %) | 3055 (0.3 %) | 3299 (0.4 %) |
| head waits on a D$ miss | 3913 (0.4 %) | 3635 (0.4 %) | 3805 (0.4 %) | 3454 (0.4 %) |
| head executes: divide | 4142 (0.4 %) | 3867 (0.4 %) | 3911 (0.4 %) | 3936 (0.4 %) |
| head executes: load, D$ hit | 104693 (10.0 %) | 82189 (9.1 %) | 105341 (10.0 %) | 83853 (9.2 %) |
| head executes: other | 190711 (18.2 %) | 148394 (16.5 %) | 188297 (17.8 %) | 150371 (16.5 %) |
| reorder buffer full | 0 (0.0 %) | 0 (0.0 %) | 1 (0.0 %) | 0 (0.0 %) |
| issue queue full | 472 (0.0 %) | 90 (0.0 %) | 806 (0.1 %) | 76 (0.0 %) |
| load or store queue full | 60 (0.0 %) | 51 (0.0 %) | 4 (0.0 %) | 3 (0.0 %) |
| other | 15115 (1.4 %) | 9251 (1.0 %) | 14654 (1.4 %) | 9128 (1.0 %) |

Checks: the cycle counts of all 12 runs equal those of the builds without `CycleState`; `IssueQueueSpec`, `LsqSpec`, `RobSpec`, `RecoverySpec`, `ICacheSpec` and `CoreSystemSpec` pass.
