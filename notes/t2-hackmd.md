# Task 2 (RV32IM) — development note

- Student ID: `Q36141105`
- Profile: `div_latency=66`
- Fork: https://github.com/dges5202/ca2026-mycpu
- Worksheets: `notes/t2-q1.md`, `t2-q2.md`, `t2-q3.md`
- HackMD: https://hackmd.io/@dges5202/arch2026-lab3-t2
- Module 5 video: https://youtu.be/gmfDVWAw470

---

## 1. Process

1. Exercises **2.1–2.5**: decode/mul/divider datapath + specials + handshake FSM.
2. Exercise **2.6**: `done` was wired to `req.ready` (high in Idle → division “done” in cycle 0). Fixed to `!io.m.div || divider.io.resp.valid`.
3. Chisel literals: `"h80000000".U` / `"hFFFFFFFF".U`.
4. Public checks and report measurements below.

---

## 2. Test logs

### Public logs refresh (**2026-12-17**, origin quiz `27c13e7`)

Raw capture under `build/t2-logs-refresh/`.

#### `make test-programs` (ARCH=`rv32im`)

```text
PASS add (exit 0, 1 lines, cycles=570 instret=570)
PASS lw (exit 0, 1 lines, cycles=355 instret=355)
PASS beq (exit 0, 1 lines, cycles=211 instret=211)
PASS fibonacci (exit 0, 6 lines, cycles=2552640 instret=2552640)
PASS quicksort (exit 0, 2 lines, cycles=26150 instret=25606)
PASS sb (exit 0, 11 lines, cycles=14661 instret=10037)
PASS strings (exit 0, 9 lines, cycles=13602 instret=8570)
PASS muldiv (exit 0, 31 lines, cycles=176920 instret=92354)
PASS jit (exit 42, 1 lines, cycles=792 instret=792)
PASS qrcode (exit 0, 132 lines, cycles=3704176 instret=3205294)
PASS dhrystone (exit 0, 17 lines, cycles=272217 instret=270653)
PASS duremark (exit 0, 7 lines, cycles=941560 instret=938432)
PASS quiz-arith (exit 0, 7 lines, cycles=3681631 instret=3401335)
PASS quiz-sine (exit 0, 5 lines, cycles=4844971 instret=4841843)
PASS quiz-nn (exit 0, 7 lines, cycles=4155803 instret=4147779)
PASS quiz-enc (exit 0, 11 lines, cycles=4413463 instret=4409723)
check-model (expected): PASS (16 programs, T2, rv32im)
```

#### `make check-rv32emu`

```text
PASS add (exit 0, a0 0, 1 lines, cycles=570 instret=570)
PASS lw (exit 0, a0 0, 1 lines, cycles=355 instret=355)
PASS beq (exit 0, a0 0, 1 lines, cycles=211 instret=211)
PASS fibonacci (exit 0, a0 0, 6 lines, cycles=2552640 instret=2552640)
PASS quicksort (exit 0, a0 0, 2 lines, cycles=26150 instret=25606)
PASS sb (exit 0, a0 0, 11 lines, cycles=14661 instret=10037)
PASS strings (exit 0, a0 0, 9 lines, cycles=13602 instret=8570)
PASS muldiv (exit 0, a0 0, 31 lines, cycles=176920 instret=92354)
PASS jit (exit 42, a0 42, 1 lines, cycles=792 instret=792)
PASS qrcode (exit 0, a0 0, 132 lines, cycles=3704176 instret=3205294)
PASS dhrystone (exit 0, a0 0, 17 lines, cycles=272217 instret=270653)
PASS duremark (exit 0, a0 0, 7 lines, cycles=941560 instret=938432)
PASS quiz-arith (exit 0, a0 0, 7 lines, cycles=3681631 instret=3401335)
PASS quiz-sine (exit 0, a0 0, 5 lines, cycles=4844971 instret=4841843)
PASS quiz-nn (exit 0, a0 0, 7 lines, cycles=4155803 instret=4147779)
PASS quiz-enc (exit 0, a0 0, 11 lines, cycles=4413463 instret=4409723)
check-model (rv32emu): PASS (16 programs, T2, rv32im)
```

#### `make check-uart`

```text
PASS uart (console on the UART): 62 bytes echoed in order, cycles=16731 instret=16595
PASS uart (console on PUTC): 62 bytes echoed in order, cycles=11768 instret=11632
check-model (uart): PASS
```

#### `make cosim-programs`

```text
PASS quicksort: 25606 records in 26150 cycles (544 without a record) agree with the golden model, exit 0
PASS sb: 10037 records in 14661 cycles (4624 without a record) agree with the golden model, exit 0
PASS strings: 8570 records in 13602 cycles (5032 without a record) agree with the golden model, exit 0
PASS muldiv: 92354 records in 176920 cycles (84566 without a record) agree with the golden model, exit 0
PASS qrcode: 3205294 records in 3704176 cycles (498882 without a record) agree with the golden model, exit 0
PASS dhrystone: 270653 records in 272217 cycles (1564 without a record) agree with the golden model, exit 0
PASS duremark: 938432 records in 941560 cycles (3128 without a record) agree with the golden model, exit 0
PASS quiz-arith: 3401335 records in 3681631 cycles (280296 without a record) agree with the golden model, exit 0
PASS quiz-sine: 4841843 records in 4844971 cycles (3128 without a record) agree with the golden model, exit 0
PASS quiz-nn: 4147779 records in 4155803 cycles (8024 without a record) agree with the golden model, exit 0
PASS quiz-enc: 4409723 records in 4413463 cycles (3740 without a record) agree with the golden model, exit 0
PASS fibonacci: 2552640 records in 2552640 cycles (0 without a record) agree with the golden model, exit 0
PASS jit: 792 records in 792 cycles (0 without a record) agree with the golden model, exit 42
```


### `make test` (from `2-rv32im/`)

```text
Total number of tests run: 70
Suites: completed 14, aborted 0
Tests: succeeded 70, failed 0, canceled 0, ignored 0, pending 0
All tests passed.
```

(README’s printed example still says **67** tests; this measured run reports **70** / 14 suites. Why the README example differs was not re-verified here.)

### `make test-riscv-tests`

```text
rv32ui: 40 of 40 passed
rv32um: 8 of 8 passed
```

### MUTANT (`make test-riscv-tests MUTANT=…` — must fail)

All four mutants from `make list-mutants` fail as required (`EXIT:2`):

| MUTANT | rv32ui | rv32um |
|--------|--------|--------|
| `sra` | **37**/40 | 8/8 |
| `no-sign-fix` | 40/40 | **6**/8 |
| `mulh-unsigned` | 40/40 | **7**/8 |
| `no-div-stall` | 40/40 | **4**/8 |

### `make test-programs`

Raw per-program archive was not kept under `build/t2-logs/` (only extra-mutant scraps). Earlier stub-era note (superseded by 2026-12-17 refresh below): C programs **PASS**, quiz-* **FAIL**. Quizzes are now complete on origin `27c13e7`; refreshed T1 PASS blocks live in `notes/t1-hackmd.md` / `build/t1-logs-quiz-refresh/`.

### `make check-rv32emu`

Stub-era gate: C set vs emu OK; quiz-* failed self-checks under stubs. Current quiz PASS vs emu is on T1 refresh (`build/t1-logs-quiz-refresh/04-check-rv32emu.log`).

### `make cosim-programs`

```text
# measured (stub era): listed programs PASS vs golden; quiz-* retire agreed with nonzero exits. Post-`27c13e7` quiz cosim PASS: see T1 refresh log.
```

### `make check-uart`

```text
PASS uart (console on the UART)
PASS uart (console on PUTC)
check-model (uart): PASS
```

(Full timed lines were not re-captured in this edit; T1/T3 uart logs under `build/t*-logs/05-check-uart.log` show the same PASS wording with cycle counts.)

### Benchmark CSV (`make bench` → `build/bench/t2.csv`)

Three variants: `div34-rv32i`, `div34-rv32im`, `div66-rv32im`. Headline rv32im scores: Dhrystone **1170** DMIPS/MHz×1000; DureMark **21714**.

```csv
task,variant,arch,benchmark,cycles,instret,cpi,score,score_unit,run_cycles,run_instret,run_cpi,exit
T2,div34,rv32i,dhrystone,244583,244582,1.000,1163,DMIPS/MHz*1000,276699,276699,1.000,0
T2,div34,rv32i,duremark,1909742,1909844,1.000,10472,DureMark/MHz*1000,1940413,1940413,1.000,0
T2,div34,rv32i,qrcode-table-L,1071315,1071306,1.000,-,-,5569372,5569372,1.000,0
T2,div34,rv32i,qrcode-table-M,1061134,1061125,1.000,-,-,5569372,5569372,1.000,0
T2,div34,rv32i,qrcode-table-Q,1455952,1455943,1.000,-,-,5569372,5569372,1.000,0
T2,div34,rv32i,qrcode-table-H,1881639,1881630,1.000,-,-,5569372,5569372,1.000,0
T2,div34,rv32i,qrcode-bitwise-L,1136205,1136196,1.000,-,-,5951223,5951223,1.000,0
T2,div34,rv32i,qrcode-bitwise-M,1170105,1170096,1.000,-,-,5951223,5951223,1.000,0
T2,div34,rv32i,qrcode-bitwise-Q,1576484,1576475,1.000,-,-,5951223,5951223,1.000,0
T2,div34,rv32i,qrcode-bitwise-H,1972512,1972503,1.000,-,-,5951223,5951223,1.000,0
T2,div34,rv32im,dhrystone,243083,243082,1.000,1170,DMIPS/MHz*1000,272217,270653,1.006,0
T2,div34,rv32im,duremark,921043,921145,1.000,21714,DureMark/MHz*1000,941560,938432,1.003,0
T2,div34,rv32im,qrcode-table-L,722306,630123,1.146,-,-,3704176,3205294,1.156,0
T2,div34,rv32im,qrcode-table-M,730274,637717,1.145,-,-,3704176,3205294,1.156,0
T2,div34,rv32im,qrcode-table-Q,959320,825487,1.162,-,-,3704176,3205294,1.156,0
T2,div34,rv32im,qrcode-table-H,1200144,1023199,1.173,-,-,3704176,3205294,1.156,0
T2,div34,rv32im,qrcode-bitwise-L,787187,695004,1.133,-,-,4086062,3587112,1.139,0
T2,div34,rv32im,qrcode-bitwise-M,839236,746679,1.124,-,-,4086062,3587112,1.139,0
T2,div34,rv32im,qrcode-bitwise-Q,1079847,946014,1.141,-,-,4086062,3587112,1.139,0
T2,div34,rv32im,qrcode-bitwise-H,1291021,1114076,1.159,-,-,4086062,3587112,1.139,0
T2,div66,rv32im,dhrystone,243083,243082,1.000,1170,DMIPS/MHz*1000,273689,270653,1.011,0
T2,div66,rv32im,duremark,921043,921145,1.000,21714,DureMark/MHz*1000,944504,938432,1.006,0
T2,div66,rv32im,qrcode-table-L,809058,630123,1.284,-,-,4173866,3205316,1.302,0
T2,div66,rv32im,qrcode-table-M,817378,637717,1.282,-,-,4173866,3205316,1.302,0
T2,div66,rv32im,qrcode-table-Q,1085272,825487,1.315,-,-,4173866,3205316,1.302,0
T2,div66,rv32im,qrcode-table-H,1366672,1023199,1.336,-,-,4173866,3205316,1.302,0
T2,div66,rv32im,qrcode-bitwise-L,873939,695004,1.257,-,-,4555662,3587112,1.270,0
T2,div66,rv32im,qrcode-bitwise-M,926340,746679,1.241,-,-,4555662,3587112,1.270,0
T2,div66,rv32im,qrcode-bitwise-Q,1205799,946014,1.275,-,-,4555662,3587112,1.270,0
T2,div66,rv32im,qrcode-bitwise-H,1457549,1114076,1.308,-,-,4555662,3587112,1.270,0
```

### Bootcamp patch (`make bootcamp-patch` → `build/bootcamp.patch`)

Against pinned bootcamp `1fdc4d1b0071` (7 Module 5 exercise files: Alu, BranchUnit, DecodeRows, Forward, LoadExtend, PipelineFlush, UartTx). Regenerated **2026-12-14** (`make bootcamp-patch`; 156 lines).
Handout item 7 asks for the **file** on the Google form with the Module 5 video — this note keeps that pointer. An older commit (`403e896`) still contains a full paste; that history is left alone (no rewrite). Submit the current `build/bootcamp.patch` file on the form.

---

## 3. Exercises explained (2.5 + 2.6)

Evidence below is the **2nd** `div` of the Q1 run (`DIV_LATENCY=34`, `pc=80000da4`, `0x22/0x1`). Wave times are from `q3-div34.fst` (ps ≈ 2× cycle index in this dump).

### Retire-log (stall length)

```text
pc=80000da0 inst=40688333 ... rd=6 val=00000001
idle 34
pc=80000da4 inst=031dcdb3 next=80000da8 rd=27 val=00000022
```

### 2.5 Handshake — cycle walk

| Phase | About | `req.valid` | `req.ready` | `busy` | `resp.valid` | `state` |
|-------|-------|-------------|-------------|--------|--------------|---------|
| Before fire | Idle | 0 | 1 | 0 | 0 | Idle |
| Fire (~25483) | capture `x/y` on `req.fire`; leave Idle | 1 | 1→0 | 0→1 | 0 | →Setup |
| Setup | clear `remainder`/`count`; signed magnitude / specials | 0 | 0 | 1 | 0 (or 1 if special) | Setup |
| Iterate | 32 restoring steps on `x`/`y`/`remainder` | 0 | 0 | 1 | 0 | Iterate |
| Finish / resp (~25551) | one-cycle answer | 0 | 0 | 1→0 | **1** | Finish→Idle |

Outputs are **Mealy** w.r.t. `kill` / specials: `ready = (state==Idle) ∧ ¬kill`; `resp.valid` also depends on `!kill` and `is_special` in Setup; `busy` tracks non-Idle. Kill forces Idle and drops accept/answer.

### 2.6 Stall — `done` must track `resp.valid`

**Bug:** `io.done := !div || req.ready`. In Idle, `ready=1`, so a `div` looked **done in cycle 0** while the divider had only just accepted (or not even started iterating). Specs: `T2ExecuteSpec` (`done in cycle 0 of 1`), then Stall / `T2CpuSpec`.

**Fix** (`Execute.scala`):

```scala
io.done := !io.m.div || divider.io.resp.valid
```

| During stall | `done` | `completes` | `regs_io_wen` | `pc` |
|--------------|--------|-------------|---------------|------|
| mid-iterate | 0 | 0 | 0 | holds `80000da4` |
| resp cycle | 1 | 1 | 1 (rd write) | then advances |

If `completes` ignored `done`, the wave would retire in the issue cycle (no `idle 34`), PC would leave early, and **`T2ExecuteSpec` / cosim would fail first**.

GTKWave for this same division appears once under Q3 below (same upload).

---

## 4. Report questions

### Q1 (`QR_TEXT=MYCPU Q36141105 398`)

| Model | cycles | instret |
|-------|--------|---------|
| 34 | 2331501 | 2060929 |
| 66 | 2586157 | 2060929 |

`Nn=7958`, `Ns=0`; retire-log confirms 7958×`idle 34`. **instret identical** across latencies (stalls add cycles, not retired instructions).

### Q2 (`LOOPS=2000`)

| | perf cycles | sim cycles |
|--|-------------|------------|
| rv32im | 972083 | 1001271 |
| rv32i | 978083 | 1010815 |

M barely moves Dhrystone (almost no divides in the timed loop). Soft `__udivsi3` bodies ~12–166 insts; **small operands** can beat fixed HW latency 66.

### Q3 — one division (34÷1)

- **2nd** M-div in Q1 run (`DIV_LATENCY=34`): `pc=80000da4` `inst=031dcdb3`
- operands `0x22 / 0x1` → result `0x22`; fire≈8611, resp≈8645 (`idle 34`)
- FST: `build/q1/q3.fst` (`+trace-start=8580`); trimmed `build/q1/q3-div34.fst`

![image](https://hackmd.io/_uploads/HJrBfixxme.png)

#### Hand-check (restoring, first 2 iterations)

Start after Setup: `R=0`, `X=0x00000022`, `Y=1`.
`partial = (R<<1) + X(31)`; fit ⇒ `R=partial−Y`, bit=1; else `R=partial`, bit=0; `X:=(X<<1)|bit`.

| After iter | `partial` | fit? | new `R` | new `X` | `count` |
|------------|-----------|------|---------|---------|---------|
| 1 | `0` | no (`0 < 1`) | `0` | `0x00000044` | 1 |
| 2 | `0` | no (`0 < 1`) | `0` | `0x00000088` | 2 |

Wave: `count=1` → `x=0x44`; `count=2` → `x=0x88`. Early iters only MSB zero-shifts; interesting bits of `0x22` appear ~26 steps later. Final quotient `0x22`, remainder `0`.

If `completes` did not wait for execute `done`: early retire / wrong cycle → cosim or `T2ExecuteSpec` (`done in cycle 0`) fails first.

---

## 5. AI-use disclosure

- **Mode:** AI-assisted (**Cursor** and **Claude**) for measurement packaging, note sync, and wording polish; student owns mul/div blanks, 2.6 fix, and Q write-ups.
- **Use log:**

| Task | Affected part | What AI produced / how handled | Decisions kept by student |
|------|---------------|--------------------------------|---------------------------|
| T2 | RTL / 2.6 | Cursor debug discussion around `done` vs `resp.valid` | Fix line and explanation |
| T2 | Q1–Q3 + wave | Cursor/Claude helped format tables / HackMD upload | Predictions, hand-check iters, screenshot |
