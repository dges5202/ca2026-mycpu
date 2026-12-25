# M7 attribution: CoreMark

Rules: D-103, D-105 (choose on CoreMark alone), D-108 (pads 0, 644, 1280). Each row is `RsdMatched` plus the named change; a configuration is built
with `CONFIG=<name> scripts/build-bench-sim.sh <dir>`. Cycles: [`m7-coremark.csv`](m7-coremark.csv). Only CoreMark IPC is looked at until the best
configuration is committed.

| configuration | change | direction tables (bits) | pad 0 | pad 644 | pad 1280 | mean IPC | vs `RsdMatched` | vs RSD |
|---|---|---|---|---|---|---|---|---|
| `RsdMatched` | none | 4096 | 0.9588 | 0.9784 | 0.9651 | **0.9674** | +0.0 % | +4.4 % |
| `Tage` | TAGE in place of gshare | 4096 | 1.1035 | 1.1120 | 1.1150 | **1.1102** | +14.8 % | +19.8 % |
| `TageTag8` | TAGE, 8-bit tags | 4352 | 1.1105 | 1.1108 | 1.1231 | **1.1148** | +15.3 % | +20.3 % |
| `TageNoGate` | TAGE, and jumps that hit the BTB are always predicted taken | 4096 | 1.1108 | 1.1235 | 1.1119 | **1.1154** | +15.3 % | +20.4 % |
| `CrossLine` | fetch may span 2 lines | 4096 | 0.9621 | 0.9673 | 0.9592 | **0.9628** | -0.5 % | +3.9 % |
| `TageCrossLine` | `Tage` and `CrossLine` | 4096 | 1.1187 | 1.1184 | 1.1348 | **1.1240** | +16.2 % | +21.3 % |
| `Window` | ROB, IQ, LQ, SQ, registers doubled (D-110) | 4096 | 0.8576 | 0.8516 | 0.8519 | **0.8537** | -11.7 % | -7.9 % |
| `WindowRet4` | `Window`, flushed IQ entries return 4 a cycle | 4096 | 0.9592 | 0.9783 | 0.9416 | **0.9597** | -0.8 % | +3.6 % |
| `TageCrossWindow` | `TageCrossLine` and `Window` | 4096 | 1.0223 | 1.0347 | 1.0023 | **1.0198** | +5.4 % | +10.0 % |
| `TageCrossWindowRet4` | `TageCrossLine` and `WindowRet4` | 4096 | 1.1230 | 1.1383 | 1.0748 | **1.1120** | +15.0 % | +20.0 % |
| `Width4` | 4 wide, 3 int ALUs, fetch across lines (D-112) | 4096 | 0.9582 | 0.9587 | 0.9599 | **0.9589** | -0.9 % | +3.5 % |
| `TageWidth4` | `Tage` and `Width4` | 4096 | 1.2038 | 1.2145 | 1.2207 | **1.2130** | +25.4 % | +30.9 % |
| `TageWidth4Alu4` | the same with 4 int ALUs | 4096 | 1.2123 | 1.2276 | 1.2302 | **1.2234** | +26.5 % | +32.0 % |
| `TageWidth4Window` | `TageWidth4` and `WindowRet4`: all four changes | 4096 | 1.2125 | 1.1991 | 1.1942 | **1.2019** | +24.3 % | +29.7 % |
| RSD | | 4096 | 0.9217 | 0.9431 | 0.9153 | **0.9267** | | |

## TAGE

Layout of D-041 with the rules of D-048. Storage, table by table (valid bits counted):

| table | entries | history | bits per entry | bits |
|---|---|---|---|---|
| base | 512 | 0 | 2 (counter) | 1024 |
| T1 | 128 | 5 | 12 (valid 1, useful 1, counter 3, tag 7) | 1536 |
| T2 | 64 | 15 | 12 | 768 |
| T3 | 64 | 44 | 12 | 768 |
| total | | | | **4096**, as gshare's 2048 x 2 |

- The version tried on RSD had 8-bit tags and a valid bit on top, 4352 bits. The spec asks for the same storage, so `Tage` uses 7-bit tags;
  `TageTag8` shows what the missing bit costs.
- Not in the table storage: the global history grows from 10 to 44 bits, also in every copy that travels with a uop and in the LQ.
- EX mispredicts over the whole run fall from 6584 to 3851 (mean of the three).
- **Assumption: all tables are read, compared and chosen in the one IF cycle.** Timing has not been checked with Vivado. The version that does not
  need it (I-1) pays some cycles when the tagged tables disagree with the base table, so it would gain less.
- TAGE is trained by conditional branches only, but with `gateUncondByPht` (RSD's rule, D-098) a jump is still predicted taken only if the
  direction predictor says so. `TageNoGate` drops that: decode redirects fall from 1717 to 437.
- The variants differ by less than one configuration differs between layouts (about 1 %), so CoreMark does not separate them.
- Update: one branch a cycle, the second of a cycle waits in the queue, as for gshare here. The version on RSD wrote both in one cycle.

Checks: `TageSpec` compares every prediction with a software model written from the rules (12000 updates, every table and the replacement rule
used); CoreMark (pad 644), Dhrystone and ud match Spike on every commit on `Tage` and `TageNoGate`; the 49 co-simulation
tests pass on `Tage` (`SPEC_CONFIG=Tage`). Not run on `Tage`: the other unit tests and ACT4 (M8).
`RsdMatched` is unchanged: same Verilog except for the order of declarations and names, same CoreMark cycles on the three layouts.

## Fetch across lines

A fetch may span 2 lines (`fetchMaxLines = 2`, D-109). The next line comes along when it is in the I$ too; if not, the first line's instruction goes ahead alone
and the next line is asked for in the next cycle, so a miss costs what it did. The I$ needs a second read port, always of the neighbouring set.

| | `RsdMatched` | `CrossLine` | `TageCrossLine` |
|---|---|---|---|
| instructions delivered per fetch cycle | 1.77 | 1.86 | 1.86 |
| EX mispredicts (mean of the three) | 6584 | 7074 | 3961 (`Tage`: 3851) |

(A fetch cycle is one in which a group leaves IF; whole run, wrong path included.)

- **Alone it gains nothing on CoreMark: -0.5 %.** More instructions arrive per fetch, but gshare mispredicts 7 % more often.
  Two thirds of the extra mispredicts are in `core_state_transition`. Likely reason, not proven: both slots of a group look up with the history from before
  the group, and with crossing the same branch is sometimes in slot 0 and sometimes in slot 1, so it trains more PHT entries.
- **On top of TAGE it gains +1.2 %.** Interaction: +16.2 % together against +14.3 % if the two were independent.
- Differences of about 1 % are as large as those between layouts, so only the sign on all three layouts says something: with TAGE all three gain; alone two of the three lose.

Checks: `FetchCrossLineSpec` (random misses, stalls, predicted jumps and redirects against the expected instructions; 2 instructions from any start once the
lines are cached; with 1 line it stops at the end of a line); CoreMark (pad 644), Dhrystone and ud match Spike on every commit on both
configurations; the 49 co-simulation tests pass on `CrossLine`. `RsdMatched` has the same Verilog except for names and the new counter outputs.

## Window

ROB 128, IQ 32, LQ 32, SQ 32, 128 physical registers (D-110). The replay queue stays at 20.

- **Doubling the sizes alone makes CoreMark slower: -11.7 %; on top of `TageCrossLine` -9.3 %.**
- **Cause, confirmed by a control build:** after a flush the IQ returns its entries to the free list 2 a cycle over the whole queue, and rename waits for
  all of them (RSD's rule, D-088). With 16 entries that is 8 cycles and one more; with 32 it is 16 and one more, after every mispredict. `WindowRet4`
  returns 4 a cycle, so the wait is as long as in `RsdMatched`: -0.8 % and -1.1 %.
- **So even then the larger window does not help CoreMark.** The [cycle accounting](m7-cycle-accounting.md) shows why: the ROB is almost never full, and the IQ is full as
  often with 32 entries as with 16, because its instructions wait for operands. Meanwhile the ROB walk after a flush has more to undo.
- With `WindowRet4` the layouts differ by up to 6 %, more than in the other configurations.
- Cost, not measured yet (M9): wakeup and select over 32 entries, the LQ and SQ address comparisons, and the register file's ports are the likely critical
  paths. The student named this risk in D-110.

Checks: `IssueQueueSpec`, `LsqSpec`, `RobSpec`, `RecoverySpec`, the rename specs and `ReplayQueueSpec` on `Window` (`SPEC_CONFIG=Window`), `IssueQueueSpec` also on
`WindowRet4`; CoreMark (pad 644), Dhrystone and ud match Spike on every commit on all four configurations; the 49 co-simulation tests pass on
`WindowRet4`. `RsdMatched` has the same Verilog as before.

## What the wait for the issue queue's return costs (D-146)

After a flush the issue queue returns the flushed entries to its free list `iqReturnWidth` a cycle, and rename waits for all of them (RSD's rule, D-088); with 16 entries and
2 a cycle that is 8 cycles and one more. Measured on the 19 programs (cycles checked against the base; each row is one change to the base of its width):

| | CoreMark IPC | change | Dhrystone IPC | geo-mean of the 19 | change |
|---|---:|---:|---:|---:|---:|
| `RsdMatched` (base, return 2) | 0.9646 | | 1.4002 | 0.8708 | |
| return 4 a cycle | 1.0055 | +4.2 % | 1.4246 | 0.8955 | +2.8 % |
| return 8 a cycle | 1.0040 | +4.1 % | 1.4246 | 0.8965 | +3.0 % |
| rename does not wait (`iqRenameHold = false`) | 1.0023 | +3.9 % | 1.4246 | 0.8948 | +2.8 % |
| `TageWidth3Alu3Slot` (base, return 2) | 1.1864 | | 1.9201 | 1.0145 | |
| return 4 a cycle | 1.2183 | +2.7 % | 1.9250 | 1.0334 | +1.9 % |
| return 8 a cycle | 1.2403 | +4.5 % | 1.9251 | 1.0383 | +2.3 % |
| rename does not wait | 1.2259 | +3.3 % | 1.9251 | 1.0365 | +2.2 % |
| 32 entries, return 8 (as many cycles as 16 with 4) | 1.1977 | +0.9 % | 1.8664 | 1.0294 | +1.5 % |

- **The wait is worth 3 to 4.5 % of CoreMark on both widths**, about the same on 2 and 3 lanes. It is not what makes the 3-wide core disappointing: 3 lanes over 2 give
  `Tage` 1.1102 -> `TageWidth3Alu3Slot` 1.1864, +6.9 % for 50 % more width, and removing the wait adds 3 to 4 % to both.
- The three variants differ by up to 1.8 % from one another on 3 lanes (+2.7, +4.5, +3.3 %) and in another order on 2 lanes (+4.2, +4.1, +3.9 %): this is the layout effect
  noted under Window (the free list order sets which lane an entry gets). Do not rank the variants by these numbers; only "the wait costs 3 to 4.5 %" is supported.
- A 32-entry queue is not better than 16 at the same wait (+0.9 % against +2.7 %, and Dhrystone is lower): the lane balance (16 entries over 3 lanes is 6/5/5) is not the limit.
- Hardware, not measured: `iqRenameHold = false` removes logic and a stall term; return 4 or 8 a cycle adds 2 or 6 write ports to the free list.
- Adopted for `Tage` and every configuration built on it (D-147); `RsdMatched` and the configurations above that attribute one change to it keep RSD's rule. The tables
  of this file were measured before, with the wait.

## Width

Fetch, decode, rename and commit 4 wide (D-112), with issue classes int 3 (or 4), complex 1, load 1, store 1. A fetch spans at most 2 lines, so one that starts in the
middle of a line delivers at most 3; a 4-wide fetch cannot be measured without fetch across lines. The ROB walk undoes 4 renames a cycle, as it follows the
rename width. All other sizes as `RsdMatched`.

- **Alone it does not help CoreMark: -0.9 %. On top of TAGE it gives +9.3 % against `Tage` and +7.9 % against `TageCrossLine`.**
- **Interaction:** TAGE alone +14.8 %, width alone -0.9 %; independent effects would give +13.8 %, measured +25.4 %.
- With gshare the wide core mispredicts 8562 times at execute, `RsdMatched` 6584, and with TAGE 4066, `TageCrossLine` 3961 (means). The same guess as for fetch across
  lines, not verified: a group's slots share the history from before the group, and more instructions are fetched before a branch trains the table.
- **A fourth int ALU gives +0.9 %**, all three layouts gain.
- **The larger window on top: -0.9 %**, although the 16-entry IQ is now full in 27 % of cycles (19 % with 32). With it the core mispredicts 4743 times
  and has 78 ordering violations over the three runs, not 24. Why the mispredicts rise is not traced.
- Instructions per fetch cycle: `Width4` 3.09, `TageWidth4` 3.08, `TageWidth4Alu4` 3.08, `TageWidth4Window` 3.11.
- Found on the way: with 3 or more int lanes the predictor's training queue dropped results of the middle lanes. Now every lane after the first has a queue; with 2 lanes it is as before.

Checks: the unit specs of reorder buffer, front end and IQ at 2 wide; `RobWidthSpec` (software model, 2 and 4 wide) and `FetchCrossLineSpec` (4 wide) are new; IQ, rename, LSQ, core, system
and interrupt specs on `Width4` (one IQ case is written for 2 int lanes and is skipped there; the random case covers 3); CoreMark (pad 644), Dhrystone and ud match Spike on every commit on all four
configurations; the 49 co-simulation tests pass on `TageWidth4Alu4`. `RsdMatched` takes the same cycles as before on all three layouts.

## Why the mispredicts rise

Counted over whole runs, means of the three layouts. "At execute" is the number used above and includes wrong-path branches; "committed" counts only branches and jumps that commit
(`br_miss_commit` of `bench-sim`).

| Configuration | At execute | Committed | Mean IPC |
|---|---:|---:|---:|
| `RsdMatched` | 6585 | 6272 | 0.9673 |
| `CrossLine` | 7074 | 6678 | 0.9628 |
| `CrossLineSlot` | 6897 | 6507 | 0.9706 |
| `Width4` | 8562 | 8030 | 0.9589 |
| `Width4Slot` | 7744 | 7296 | 1.0029 |
| `Width4Train` | 8406 | 7881 | 0.9592 |
| `Width4SlotTrain` | 7973 | 7478 | 0.9858 |
| `TageCrossLine` | 3961 | 3744 | 1.1240 |
| `TageWidth4` | 4067 | 3883 | 1.2130 |
| `TageWidth4Slot` | 3967 | 3790 | 1.2113 |
| `TageWidth4Alu4Slot` | 3845 | 3751 | 1.2429 |
| `TageWidth4Window` | 4743 | 4183 | 1.2019 |

Two control builds, each one switch:

- **`…Slot` (`ghPerSlot`): each slot of a fetch group is looked up with the history that includes the conditional branches before it in the group.** As RSD, the whole group uses the history from
  before the group, so a branch sees another history, and trains another counter, depending on its slot. After a mispredict the group's earlier branches are also missing from the restored history.
- **`…Train` (`phtTrainCurrent`):** gshare training adds to the counter in the table, not to the one read at fetch.

Findings:

- **The shared history is a cause, and not the only one.** With gshare the per-slot history takes back 42 % of the extra committed mispredicts of `Width4` and 42 % of those of
  `CrossLine`; IPC +4.6 % and +0.8 %.
- **How the counter is trained is not the cause:** -1.9 % committed mispredicts alone, +2.5 % on top of the per-slot history.
- The rest of the rise with gshare is not explained. That more branches are fetched before one trains the table is only a guess.
- **With TAGE there is little to take back:** `TageWidth4` commits +3.7 % mispredicts against `TageCrossLine`. The per-slot history changes IPC by -0.1 % with 3 int ALUs
  (two layouts lose, one gains) and by +1.6 % with 4 (all three gain), so about the size of the layout noise. `TageWidth4Alu4Slot` has the highest mean so far, 1.2429 (+34.1 % vs RSD).
- **The larger window's rise is half wrong path:** +16.6 % at execute, +7.7 % committed. The cause of the committed part is not traced.

Checks: `RsdMatched` takes the same cycles, and the training switch leaves its Verilog unchanged; all front-end, ROB and recovery specs pass with the switches off; CoreMark (pad 644), Dhrystone and ud match Spike on every commit on `Width4Slot`, `Width4Train`,
`Width4SlotTrain`, `TageWidth4Slot` and `TageWidth4Alu4Slot`. The 49 co-simulation tests pass on `TageWidth4Alu4Slot`, not run on the others.
`SlotHistorySpec` (random groups; gshare, TAGE and the switch off) checks the history of each slot. The front-end, ROB, recovery, system and interrupt specs run on `TageWidth4Alu4Slot`; two cases
written for 2 wide or for the gshare module are skipped there. `RobWidthSpec` now also sends a second flush during a walk, at 2 and 4 wide.

## Everything together

`TageWidth4Alu4SlotWindow`: TAGE, cross-line, 4 wide with 4 int ALUs (D-114), per-slot history, and the larger window with 4 IQ entries returned per cycle.

| pad | `TageWidth4Alu4Slot` | `TageWidth4Alu4SlotWindow` | change |
|---:|---:|---:|---:|
| 0 | 1.2237 | 1.2719 | +3.9 % |
| 644 | 1.2441 | 1.2243 | -1.6 % |
| 1280 | 1.2610 | 1.2466 | -1.1 % |
| mean | 1.2429 | 1.2476 | +0.4 % |

The mean is the highest, but two of three layouts are slower: the difference is inside the layout noise. CoreMark (pad 644), Dhrystone and ud match Spike on every commit; the 49 co-simulation tests were not run on it.
