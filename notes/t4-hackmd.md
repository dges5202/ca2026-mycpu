# Task 4 (Five-Stage Pipeline) — development note

- Student ID: `Q36141105`
- Profile (`make my-params`):
  - `T4.Q1.I_WAIT = 4`, `T4.Q1.D_WAIT = 1`, `T4.Q1.VARIANT = Forward`
  - `T4.Q2.SEQUENCE = ALU-nop-JALR` (`addi a1, t3, 0; nop; jalr zero, 0(a1)`)
  - `T4.Q3.COUNTER = minstret`
- Fork: https://github.com/dges5202/ca2026-mycpu
- Worksheets: [`notes/t4-q1.md`](https://github.com/dges5202/ca2026-mycpu/blob/main/notes/t4-q1.md), [`notes/t4-q2.md`](https://github.com/dges5202/ca2026-mycpu/blob/main/notes/t4-q2.md), [`notes/t4-q3.md`](https://github.com/dges5202/ca2026-mycpu/blob/main/notes/t4-q3.md)
- HackMD: https://hackmd.io/@dges5202/arch2026-lab3-t4
- Module 5 video: https://youtu.be/gmfDVWAw470
- RTL commit: [`843a9ef`](https://github.com/dges5202/ca2026-mycpu/commit/843a9ef)

---

## 1. Process

1. Exercises **4.1–4.8** (`4-pipeline/src/main/scala/mycpu/pipeline/`):
   - `Stage.scala` (4.1): stage register with `enable`, `flush` priority, and `flushEvent` bubble.
   - `Hazard.scala` + `CPU.scala` (4.2): per-variant interlock (`Stall`, `Forward`, `EarlyBranch`) and `id_from_mem`.
   - `CPU.scala` (4.3–4.7): `PipelineFlush` / `fence.i` redirects, serialization (`csr`/`mret`/`wfi`/`fence.i`), MEM commit/trap, `take_interrupt` + `mem_waiting`/`mem_mip`, divider `valid`/`kill`.
   - `Fetch.scala` (4.8): any-latency fetch queue with `outstanding`/`dropping` across redirects.
2. Public logs, ACT4 summaries, and `t4.csv` captured under `build/t4-logs/` (2026-12-09/10).
   - Note: `make test` below was run with `SEEDS=50` first; re-run with default `make test` (500 seeds) before final submission if desired.
   - Note: `quiz-{arith,sine,nn,enc}` are implemented on origin `27c13e7` (T1 quiz-grade **95.1/100**). Fresh quiz PASS blocks are in **Quiz test-programs refresh (2026-12-17)** below.

---

## 2. Test logs

### Quiz `test-programs` refresh (**2026-12-17**)

All four quiz programs **PASS** on Stall / Forward / EarlyBranch after `27c13e7`. `q2-jalr` / `q3-minstret` still lack `expected.txt` (known; not quiz).

#### VARIANT=Forward

```text
PASS quiz-arith (exit 0, 7 lines, cycles=4948131 instret=3401264)
PASS quiz-sine (exit 0, 5 lines, cycles=6675996 instret=4841820)
PASS quiz-nn (exit 0, 7 lines, cycles=5699414 instret=4147762)
PASS quiz-enc (exit 0, 11 lines, cycles=5621953 instret=4409691)
FAIL q2-jalr: missing programs/q2-jalr/expected.txt
FAIL q3-minstret: missing programs/q3-minstret/expected.txt
```

#### VARIANT=Stall

```text
PASS quiz-arith (exit 0, 7 lines, cycles=6882520 instret=3401264)
PASS quiz-sine (exit 0, 5 lines, cycles=9423233 instret=4841842)
PASS quiz-nn (exit 0, 7 lines, cycles=7517916 instret=4147762)
PASS quiz-enc (exit 0, 11 lines, cycles=8103135 instret=4409691)
FAIL q2-jalr: missing programs/q2-jalr/expected.txt
FAIL q3-minstret: missing programs/q3-minstret/expected.txt
```

#### VARIANT=EarlyBranch

```text
PASS quiz-arith (exit 0, 7 lines, cycles=4823117 instret=3401264)
PASS quiz-sine (exit 0, 5 lines, cycles=6581662 instret=4841820)
PASS quiz-nn (exit 0, 7 lines, cycles=5296623 instret=4147740)
PASS quiz-enc (exit 0, 11 lines, cycles=5399213 instret=4409691)
FAIL q2-jalr: missing programs/q2-jalr/expected.txt
FAIL q3-minstret: missing programs/q3-minstret/expected.txt
```

### `make test SEEDS=50` (from `4-pipeline/`)

```text
Run completed in 18 minutes, 23 seconds.
Total number of tests run: 44
Suites: completed 10, aborted 0
Tests: succeeded 44, failed 0, canceled 0, ignored 0, pending 0
All tests passed.
```

### `make test-riscv-tests` (all three variants)

```text
Stall / Forward / EarlyBranch (each):
+ rv32ui: 40 of 40 passed
+ rv32um: 8 of 8 passed
+ t3mi: 9 of 9 passed
```

### MUTANT (`make test-riscv-tests VARIANT=Forward MUTANT=…` — must fail)

| MUTANT | Result (must fail) |
|--------|--------------------|
| `sra` | rv32ui **37**/40, rv32um 8/8, t3mi 9/9 — FAIL (exit 2) |
| `no-forward-mem` | rv32ui **0**/40, rv32um **0**/8, t3mi **0**/9 — FAIL (exit 2) |
| `no-flush` | rv32ui **0**/40, rv32um **0**/8, t3mi **4**/9 — FAIL (exit 2) |
| `mtip-bit5` | rv32ui 40/40, rv32um 8/8, t3mi **7**/9 — FAIL (exit 2) |

### `make test-programs` (18 non-quiz programs, `rv32im_zicsr`)

| Program | instret | `Stall` cycles | `Forward` cycles | `EarlyBranch` cycles |
|---------|---------|----------------|------------------|----------------------|
| `add` | 573 | 1273 | 1046 | 913 |
| `lw` | 358 | 790 | 642 | 564 |
| `beq` | 214 | 455 | 377 | 329 |
| `fibonacci` | 2552643 | 3313496 | 2872588 | 2741384 |
| `quicksort` | 25609 | 44838 | 33717 | 31368 |
| `sb` | 10040 | 22088 | 18554 | 17482 |
| `strings` | 8573 | 20989 | 17118 | 16252 |
| `muldiv` | 92357 | 251356 | 210910 | 200319 |
| `jit` (exit 42) | 795 | 1499 | 1247 | 1129 |
| `ecall` | 4745 | 8492 | 6743 | 6481 |
| `irqtrap` | 31550 | 63222 | 43780 | 40247 |
| `hazards` | 504 | 894 | 699 | 650 |

(Plus `qrcode`, `dhrystone`, `duremark`, `irqtrap-div`, `perf`, `q3work` — all PASS on all 3 variants. Quiz routines are now written on `27c13e7`; this captured block may still list stub-era quiz FAIL — see T1 note for refreshed quiz PASS logs.)

### `make check-rv32emu`

```text
Forward:     check-model (rv32emu): PASS (17 programs, T4, rv32im_zicsr)
Stall:       check-model (rv32emu): PASS (17 programs, T4, rv32im_zicsr)
EarlyBranch: check-model (rv32emu): PASS (17 programs, T4, rv32im_zicsr)
```

### `make check-uart`

```text
Forward:     PASS uart (UART console: 16788 cyc; PUTC console: 12063 cyc)
Stall:       PASS uart (UART console: 16829 cyc; PUTC console: 12235 cyc)
EarlyBranch: PASS uart (UART console: 16772 cyc; PUTC console: 11986 cyc)
```

### `make cosim-programs` (non-quiz programs, all three variants)

All 12 non-quiz `COSIM_STALL_PROGRAMS` (`fibonacci`, `quicksort`, `sb`, `strings`, `muldiv`, `jit`, `qrcode`, `dhrystone`, `duremark`, `ecall`, `perf`, `irqtrap`) agree record-by-record with the golden model on `Forward`, `Stall`, and `EarlyBranch` (exit 0).

---

## 3. ACT4 summaries (`make act4 VARIANT=…`)

All three variants (`mycpu-t4-stall`, `mycpu-t4-forward`, `mycpu-t4-earlybranch`) pass:

```text
  RESULT: All 101 tests passed.
  suite            expected      ran   passed
  ExceptionsSm            4        4        4
  I                      39       39       39
  InterruptsSm            7        7        7
  M                       8        8        8
  Sm                     28       28       28
  Zicntr                  2        2        2
  Zicsr                   6        6        6
  Zifencei                1        1        1
  Zihpm                   2        2        2
  Zmmul                   4        4        4
  PASS: 101 tests in 10 suites
```

---

## 4. Bootcamp patch (`make bootcamp-patch` → `build/bootcamp.patch`)

Against pinned bootcamp `1fdc4d1b0071` (7 Module 5 files). Regenerated **2026-12-14** (`make bootcamp-patch`; 156 lines). Submit the file on the Google form with https://youtu.be/gmfDVWAw470 — not pasted here.

---

## 5. Benchmarks (`make bench` → `build/bench/t4.csv`)

60 rows (10 workloads × 3 variants × 2 builds); `hpm_cycles - hpm_instret = hpm1 + hpm4 + hpm5 + hpm6 + hpm7 + hpm8` holds in every row.

Key `rv32im_zicsr` rows from `build/bench/t4.csv`:

| variant | arch | benchmark | cycles | instret | cpi | score | hpm1 | hpm2 | hpm4 | hpm5 |
|---------|------|-----------|--------|---------|-----|-------|------|------|------|------|
| Stall | rv32im_zicsr | dhrystone | 449539 | 243020 | 1.850 | 633 | 0 | 43509 | 119500 | 87018 |
| Stall | rv32im_zicsr | duremark | 1610536 | 921133 | 1.748 | 12418 | 0 | 142033 | 405503 | 284066 |
| Stall | rv32im_zicsr | qrcode-table-L | 1279552 | 630122 | 2.031 | - | 92174 | 83410 | 390408 | 166820 |
| Stall | rv32im_zicsr | qrcode-table-H | 2110318 | 1023198 | 2.062 | - | 176936 | 134044 | 642068 | 268088 |
| Forward | rv32im_zicsr | dhrystone | 341539 | 243020 | 1.405 | 833 | 0 | 43509 | 11500 | 87018 |
| Forward | rv32im_zicsr | duremark | 1264259 | 921133 | 1.373 | 15819 | 0 | 142033 | 59183 | 284066 |
| Forward | rv32im_zicsr | qrcode-table-L | 932478 | 630122 | 1.480 | - | 92174 | 83410 | 43334 | 166820 |
| Forward | rv32im_zicsr | qrcode-table-H | 1537199 | 1023198 | 1.502 | - | 176936 | 134044 | 68949 | 268088 |
| EarlyBranch | rv32im_zicsr | dhrystone | 321538 | 243020 | 1.323 | 885 | 0 | 43509 | 35000 | 43509 |
| EarlyBranch | rv32im_zicsr | duremark | 1226074 | 921133 | 1.331 | 16312 | 0 | 142033 | 163009 | 142033 |
| EarlyBranch | rv32im_zicsr | qrcode-table-L | 912172 | 630122 | 1.448 | - | 92174 | 83410 | 106436 | 83410 |
| EarlyBranch | rv32im_zicsr | qrcode-table-H | 1508608 | 1023198 | 1.474 | - | 176936 | 134044 | 174400 | 134044 |

---

## 6. Exercises explained (at least two, with own waveform / `+retire-log`)

### Exercise 4.2 (`Hazard.scala` — `Stall` vs `Forward` on `ALU-nop-JALR`)

From `build/t4-q2/Stall.retire` (`q2-jalr.elf`, `VARIANT=Stall`):

```text
pc=80000058 inst=000e0593 next=8000005c rd=11 val=80000064 mem=- csr=- trap=- halt=0 mip=-
pc=8000005c inst=00000013 next=80000060 rd=0  val=00000000 mem=- csr=- trap=- halt=0 mip=-
idle 1
pc=80000060 inst=00058067 next=80000064 rd=0  val=00000000 mem=- csr=- trap=- halt=0 mip=-
idle 2
pc=80000064 inst=fff28293 next=80000068 rd=5  val=00000009 mem=- csr=- trap=- halt=0 mip=-
```

- `80000058` (`addi a1, t3, 0`) writes `a1` (`rd=11`) and `8000005c` is `nop` (distance 2 before `jalr`).
- In `Stall`, `jalr` (`80000060`) reads `a1` in ID and waits until `addi` reaches WB (`write-through`), producing **`idle 1`** (1 stall bubble, `hpm4`).
- Once `jalr` resolves in EX and redirects to `target` (`80000064`), the two wrong-path instructions in IF/ID are flushed, producing **`idle 2`** (2 flush bubbles, `hpm5`).
- In `Forward` (`build/t4-q2/Forward.retire`), `a1` is forwarded from MEM/WB into EX, so the `idle 1` disappears and only `idle 2` after `jalr` remains.

### Exercise 4.4 (`CPU.scala` — Serialization of `csrr minstret`)

From `build/t4-q3/Forward.retire` (`q3-minstret.elf`, `VARIANT=Forward`):

```text
pc=80000048 inst=00a00293 next=8000004c rd=5 val=0000000a mem=- csr=- trap=- halt=0 mip=-
idle 2
pc=8000004c inst=b0202373 next=80000050 rd=6 val=00000016 mem=- csr=- trap=- halt=0 mip=-
idle 2
pc=80000050 inst=006383b3 next=80000054 rd=7 val=00000016 mem=- csr=- trap=- halt=0 mip=-
```

- When `csrr t1, minstret` (`8000004c`) enters ID, `serial_wait` holds it until EX and MEM drain (`idle 2` before `csrr`).
- While `csrr` travels through EX and MEM, `behind_serial` holds the younger `add t2, t2, t1` (`80000050`) in ID until `csrr` commits in MEM (`idle 2` after `csrr`), ensuring `minstret` reads the exact committed count (`0x16`, then `0x1a` four instructions later).

---

## 7. Questions (predict first, push, then measure)

Commit log (`git log --format='%h %ad %s' -- notes/t4-q*.md`):

```text
6e5127a Fri Dec 11 06:20:34 2026 +0800 Add Q3 program and measurement comparison
c8f7db5 Fri Dec 11 06:12:18 2026 +0800 Add Q3 prediction for counter serialization
501c499 Fri Dec 11 01:41:42 2026 +0800 Put Q2 measurement into a table
d11aacc Fri Dec 11 01:40:40 2026 +0800 Add Q2 program and measurement comparison
8536c87 Thu Dec 10 07:58:26 2026 +0800 Add Q2 prediction for the jalr hazard
6a86b4a Thu Dec 10 06:11:37 2026 +0800 Add Q1 measurement and comparison
843a9ef Thu Dec 10 03:55:05 2026 +0800 Add pipeline exercises 4.1-4.8 and Q1 prediction
```

### Q1. Wait states (`I_WAIT=4`, `D_WAIT=1`, `VARIANT=Forward`)

- Prediction commit: [`843a9ef`](https://github.com/dges5202/ca2026-mycpu/commit/843a9ef) (`notes/t4-q1.md`)
- Measurement commit: [`6a86b4a`](https://github.com/dges5202/ca2026-mycpu/commit/6a86b4a)
- Command: `make -C 4-pipeline bench-one I_WAIT=4 D_WAIT=1 VARIANT=Forward BENCH_OUT=../build/q1.csv`
- Dhrystone (`rv32im_zicsr`): predicted `cycles=612075`, `CPI=2.518`, `hpm7=96500`, `hpm6=+174036`; measured `cycles=630555`, `instret=243020`, `CPI=2.595`, `score=451`, `hpm6=192539`, `hpm7=96503` (see [`notes/t4-q1.md`](https://github.com/dges5202/ca2026-mycpu/blob/main/notes/t4-q1.md)).

### Q2. One hazard, three variants (`ALU-nop-JALR`: `addi a1, t3, 0; nop; jalr zero, 0(a1)`)

- Prediction commit: [`8536c87`](https://github.com/dges5202/ca2026-mycpu/commit/8536c87) (`notes/t4-q2.md`)
- Measurement commits: [`d11aacc`](https://github.com/dges5202/ca2026-mycpu/commit/d11aacc), [`501c499`](https://github.com/dges5202/ca2026-mycpu/commit/501c499)
- Program: `software/programs/q2-jalr/main.S` (`q2-jalr user T4` in `software/programs/MANIFEST`)
- Results (see [`notes/t4-q2.md`](https://github.com/dges5202/ca2026-mycpu/blob/main/notes/t4-q2.md); waveforms saved under `build/t4-q2/*.fst`):

| Variant | Predicted stall | Measured stall | Predicted flush | Measured flush | Total cycles (`instret=86`) |
|---------|-----------------|----------------|-----------------|----------------|------------------------------|
| `Stall` | 2 | 1 | 3 | 2 | 196 |
| `Forward` | 0 | 0 | 1 | 2 | 147 |
| `EarlyBranch` | 1 | 0 | 1 | 1 | 131 |

### Q3. Serialization (`COUNTER=minstret`)

- Prediction commit: [`c8f7db5`](https://github.com/dges5202/ca2026-mycpu/commit/c8f7db5) (`notes/t4-q3.md`)
- Measurement commit: [`6e5127a`](https://github.com/dges5202/ca2026-mycpu/commit/6e5127a)
- Program: `software/programs/q3-minstret/main.S` (`q3-minstret user T4` in `software/programs/MANIFEST`)
- Results (see [`notes/t4-q3.md`](https://github.com/dges5202/ca2026-mycpu/blob/main/notes/t4-q3.md)):

| Variant | Predicted CPI | Measured cycles (`instret=71`) | Measured CPI |
|---------|---------------|--------------------------------|--------------|
| `Stall` | 2.59 | 168 | 2.366 |
| `Forward` | 2.14 | 134 | 1.887 |
| `EarlyBranch` | 2.14 | 137 | 1.930 |

---

## 8. AI usage disclosure

- **Mode:** AI-assisted (**Cursor**) for test harness runs, log packaging, HackMD sync, and formatting; student owns all RTL blanks (4.1–4.8), `make review` answers, Q1–Q3 predictions and comparisons, and the `q2-jalr` / `q3-minstret` assembly programs.
- **Use log:**

| Task | Affected part | What AI produced / how handled | Decisions kept by student |
|------|---------------|--------------------------------|---------------------------|
| T4 | RTL bring-up (4.1–4.8) | Concept / debug discussion; student wrote blanks and `make review` answers | Stage, Hazard, Flush, Serialization, Commit, IRQ, Fetch logic |
| T4 | Q1–Q3 | Copied student predictions and comparisons **verbatim** into `notes/t4-q*.md`; ran measurement sims after predictions were pushed | Predictions, comparisons, `q2-jalr` and `q3-minstret` loops |
| T4 | Public logs + note | Ran `make` test/ACT4/bench targets, packaged log tables, synced HackMD | Evidence kept in note |
