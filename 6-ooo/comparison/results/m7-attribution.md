# M7 attribution: CoreMark

Rules: D-103, D-105 (choose on CoreMark alone), D-108 (pads 0, 644, 1280). Each row is `RsdMatched` plus the named change; a configuration is built
with `CONFIG=<name> scripts/build-bench-sim.sh <dir>`. Cycles: [`m7-coremark.csv`](m7-coremark.csv). Only CoreMark IPC is looked at until the best
configuration is committed.

| configuration | change | direction tables (bits) | pad 0 | pad 644 | pad 1280 | mean IPC | vs `RsdMatched` | vs RSD |
|---|---|---|---|---|---|---|---|---|
| `RsdMatched` | none | 4096 | 0.9588 | 0.9784 | 0.9646 | **0.9673** | +0.0 % | +4.4 % |
| `Tage` | TAGE in place of gshare | 4096 | 1.1035 | 1.1120 | 1.1150 | **1.1102** | +14.8 % | +19.8 % |
| `TageTag8` | TAGE, 8-bit tags | 4352 | 1.1105 | 1.1108 | 1.1231 | **1.1148** | +15.3 % | +20.3 % |
| `TageNoGate` | TAGE, and jumps that hit the BTB are always predicted taken | 4096 | 1.1108 | 1.1235 | 1.1119 | **1.1154** | +15.3 % | +20.4 % |
| `CrossLine` | fetch may span 2 lines | 4096 | 0.9621 | 0.9673 | 0.9592 | **0.9628** | -0.5 % | +3.9 % |
| `TageCrossLine` | `Tage` and `CrossLine` | 4096 | 1.1187 | 1.1184 | 1.1348 | **1.1240** | +16.2 % | +21.3 % |
| `Window` | ROB, IQ, LQ, SQ, registers doubled (D-110) | 4096 | 0.8576 | 0.8516 | 0.8519 | **0.8537** | -11.7 % | -7.9 % |
| `WindowRet4` | `Window`, flushed IQ entries return 4 a cycle | 4096 | 0.9592 | 0.9783 | 0.9416 | **0.9597** | -0.8 % | +3.6 % |
| `TageCrossWindow` | `TageCrossLine` and `Window` | 4096 | 1.0223 | 1.0347 | 1.0023 | **1.0198** | +5.4 % | +10.0 % |
| `TageCrossWindowRet4` | `TageCrossLine` and `WindowRet4` | 4096 | 1.1230 | 1.1383 | 1.0748 | **1.1120** | +15.0 % | +20.0 % |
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
- **So even then the larger window does not help CoreMark.** Why is not traced. To be checked with the cycle accounting: how often the ROB, the IQ or the LSQ is
  full at all in `TageCrossLine`; the ROB walk (2 entries a cycle) has more to undo; the position-based select (RSD's) picks less often the oldest of 32
  entries (I-10, reserved for the student, D-086).
- With `WindowRet4` the layouts differ by up to 6 %, more than in the other configurations.
- Cost, not measured yet (M9): wakeup and select over 32 entries, the LQ and SQ address comparisons, and the register file's ports are the likely critical
  paths. The student named this risk in D-110.

Checks: `IssueQueueSpec`, `LsqSpec`, `RobSpec`, `RecoverySpec`, the rename specs and `ReplayQueueSpec` on `Window` (`SPEC_CONFIG=Window`), `IssueQueueSpec` also on
`WindowRet4`; CoreMark (pad 644), Dhrystone and ud match Spike on every commit on all four configurations; the 49 co-simulation tests pass on
`WindowRet4`. `RsdMatched` has the same Verilog as before.
