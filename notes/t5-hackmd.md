# Task 5 (AXI4-Lite SoC + VGA) — development note

- Student ID: `Q36141105`
- Profile (`make my-params`):
  - `T5.Q1.BENCHMARK = qrcode-table-M`, `T5.Q1.VARIANT = Stall`
  - `T5.Q2.RAM_WAIT = 1`, `T5.Q2.BENCHMARK = qrcode-table-L`
  - `T5.Q3.DEVICE = PUTC` (SimCtrl `@ 0x10001004`)
- Fork: https://github.com/dges5202/ca2026-mycpu
- Worksheets: [`notes/t5-q1.md`](https://github.com/dges5202/ca2026-mycpu/blob/main/notes/t5-q1.md), [`notes/t5-q2.md`](https://github.com/dges5202/ca2026-mycpu/blob/main/notes/t5-q2.md), [`notes/t5-q3.md`](https://github.com/dges5202/ca2026-mycpu/blob/main/notes/t5-q3.md)
- HackMD: https://hackmd.io/@dges5202/arch2026-lab3-t5
- Module 5 video: https://youtu.be/gmfDVWAw470
- RTL commit: [`74c206a`](https://github.com/dges5202/ca2026-mycpu/commit/74c206a)
- Verify logs: `build/t5-verify/` (2026-12-13); Q benches/waves under `build/q1*.csv`, `build/q2.csv`, `build/t5-q2/`, `build/t5-q3/`

---

## 1. Process

1. Exercises **5.1–5.8** (`5-soc/src/main/scala/mycpu/soc/`):
   - `Axi4LiteMaster` / `Axi4LiteChecker` (5.1–5.2): registered master; checker on every interface (`datas−b_fire` style readiness).
   - `Axi4LiteXbar` (5.3): decode + arbiter; write path uses `w_known` (not `w_none`) so W can fire with AW.
   - `Axi4LiteRam` / `Axi4LiteRom` / `MemPortSlave` (5.4–5.5): wait-state RAM; ROM; MemPort shell (find-the-bug 5.5 fixed).
   - `Vga` (5.6–5.8): timing wrap on **`VTotal`** (not `VVisible`); pixel fetch / shift APIs for framebuffer reads.
2. Public logs, ACT4×3, `check-vga` / `check-shell`, lint, and `t5.csv` captured under `build/t5-verify/` and `build/bench/t5.csv`.
3. Notes: `quiz-{arith,sine,nn,enc}` are implemented on origin `27c13e7` (T1 quiz-grade **95.1/100**). Non-quiz SoC programs used for evidence PASS. Early `check-qr` in the verify script failed once with `uv: command not found`; later `check-shell` QR cases PASS. Fresh quiz PASS blocks are in **Quiz test-programs refresh (2026-12-17)** below.

---

## 2. Test logs

### Quiz `test-programs` refresh (**2026-12-17**)

All four quiz programs **PASS** on Stall / Forward / EarlyBranch after `27c13e7`. `q2-jalr` / `q3-minstret` still lack `expected.txt` (known).

#### VARIANT=Forward

```text
PASS quiz-arith (exit 0, 7 lines, cycles=6369981 instret=3401271)
PASS quiz-sine (exit 0, 5 lines, cycles=8907952 instret=4841849)
PASS quiz-nn (exit 0, 7 lines, cycles=7372500 instret=4147769)
PASS quiz-enc (exit 0, 11 lines, cycles=7581352 instret=4409698)
FAIL q2-jalr: missing programs/q2-jalr/expected.txt
FAIL q3-minstret: missing programs/q3-minstret/expected.txt
```

#### VARIANT=Stall

```text
PASS quiz-arith (exit 0, 7 lines, cycles=8290221 instret=3401271)
PASS quiz-sine (exit 0, 5 lines, cycles=11633388 instret=4841871)
PASS quiz-nn (exit 0, 7 lines, cycles=9178830 instret=4147791)
PASS quiz-enc (exit 0, 11 lines, cycles=10027824 instret=4409698)
FAIL q2-jalr: missing programs/q2-jalr/expected.txt
FAIL q3-minstret: missing programs/q3-minstret/expected.txt
```

#### VARIANT=EarlyBranch

```text
PASS quiz-arith (exit 0, 7 lines, cycles=6209028 instret=3401271)
PASS quiz-sine (exit 0, 5 lines, cycles=8764177 instret=4841849)
PASS quiz-nn (exit 0, 7 lines, cycles=6934957 instret=4147769)
PASS quiz-enc (exit 0, 11 lines, cycles=7259324 instret=4409698)
FAIL q2-jalr: missing programs/q2-jalr/expected.txt
FAIL q3-minstret: missing programs/q3-minstret/expected.txt
```

### Unit / SoC specs (`make test` from `5-soc/`)

Final run (`build/t5-verify/09-make-test.log`):

```text
Run completed in 21 minutes, 51 seconds.
Total number of tests run: 116
Suites: completed 14, aborted 0
Tests: succeeded 116, failed 0, canceled 0, ignored 0, pending 0
All tests passed.
```

(Includes straight-line fetch: **128 instructions in 128 cycles**, protocol checkers on every master/slave port.)

### `make test-riscv-tests` (all three variants)

```text
Stall / Forward / EarlyBranch (each):
+ rv32ui: 40 of 40 passed
+ rv32um: 8 of 8 passed
+ t3mi: 9 of 9 passed
+ t5bus: 4 of 4 passed
```

### MUTANT (`make test-riscv-tests MUTANT=…` — must fail)

| MUTANT | Result (must fail) |
|--------|--------------------|
| `no-decerr` | rv32ui 40/40, rv32um 8/8, t3mi **8**/9, t5bus **3**/4 — FAIL |
| `ram-wstrb-reversed` | rv32ui **36**/40, rv32um 8/8, t3mi 9/9, t5bus 4/4 — FAIL |
| `vga-no-id` | rv32ui 40/40, rv32um 8/8, t3mi 9/9, t5bus **3**/4 — FAIL |
| `uart-no-hold` | rv32ui 40/40, rv32um 8/8, t3mi 9/9, t5bus **3**/4 — FAIL |
| `sra` | rv32ui **37**/40, rv32um 8/8, t3mi 9/9, t5bus 4/4 — FAIL |

### `make test-programs` (non-quiz excerpt, Forward / `rv32im_zicsr`)

| Program | Result | cycles | instret |
|---------|--------|--------|---------|
| `add` | PASS | 1466 | 580 |
| `lw` | PASS | 904 | 365 |
| `beq` | PASS | 527 | 221 |
| `fibonacci` | PASS | 3987500 | 2552650 |
| `quicksort` | PASS | 42871 | 25616 |
| `sb` | PASS | 23681 | 10047 |
| `strings` | PASS | 21200 | 8580 |
| `muldiv` | PASS | 252247 | 92364 |
| `jit` (exit 42) | PASS | 1728 | 802 |
| `qrcode` | PASS | 5920339 | 3217141 |
| `dhrystone` | PASS | 546127 | 273310 |
| `duremark` | PASS | 1781611 | 941354 |
| `ecall` | PASS | 9498 | 4752 |
| `irqtrap` | PASS | 49478 | 31557 |
| `hazards` | PASS | 908 | 511 |
| `perf` / `q3work` | PASS | — | — |

Four quiz programs: see **Quiz `test-programs` refresh (2026-12-17)** above — all PASS. `q2-jalr` / `q3-minstret` lack `expected.txt` in `test-programs` (known; not quiz).

### `make check-uart`

```text
PASS uart (console on the UART): 62 bytes echoed in order, cycles=16897 instret=8520
PASS uart (console on PUTC): 62 bytes echoed in order, cycles=12397 instret=6377
check-model (uart): PASS
```

### `make check-rv32emu` (`build/t5-verify/13-rv32emu.log`)

User-class programs vs rv32emu (console + exit). Non-quiz **PASS** (add/lw/beq/fibonacci/quicksort/sb/strings/muldiv/jit/qrcode/dhrystone/duremark/hazards/q2-jalr). Four quiz programs PASS on T5 in the **2026-12-17** refresh above (and on T1 after `27c13e7`).

Known non-quiz mismatch in this older capture (not a quiz FAIL):

```text
FAIL q3-minstret: exit code 214, rv32emu has 0
sim: exit code 214 is outside 0..63, the range of programs
```

Honesty: T4’s `q3-minstret` (CSR `csrr` loop) exits **214** on the T5 SoC harness vs emu here — not a T5 RTL blank failure and not a quiz routine. All other listed user programs matched.

### `make cosim-programs` (non-quiz)

All listed non-quiz programs (including `vgatest`) agree record-by-record with the golden model (exit 0), e.g.:

```text
PASS fibonacci / quicksort / sb / strings / muldiv / jit / qrcode /
     dhrystone / duremark / ecall / perf / irqtrap / vgatest
```

### `make check-vga` / `check-qr` / `check-shell`

```text
PASS vgatest-1 / nyancat-1: equals the golden frame
MUTANT VGA_SHIFT=1: differs from golden (as required)
OK   check-vga
```

`check-qr` once failed in the verify script with `uv: command not found` (host tool missing). Re-covered under `check-shell`:

```text
PASS console on PUTC / UART (239 lines expected text)
PASS qr-classic / qr-logo-text decode + golden frame; nyancat-1
OK   check-shell
```

### Lint

```text
LINT SimTop.sv: no warnings
```

### Bootcamp patch (`make bootcamp-patch` → `build/bootcamp.patch`)

Against pinned bootcamp `1fdc4d1b0071` (7 Module 5 files). Regenerated **2026-12-14** (156 lines). Submit the file on the Google form with https://youtu.be/gmfDVWAw470 — not pasted here.

---

## 3. ACT4 summaries (`make act4 VARIANT=…`)

All three variants (`mycpu-t5-stall`, `mycpu-t5-forward`, `mycpu-t5-earlybranch`) pass **101/101**:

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

## 4. Benchmarks (`make bench` → `build/bench/t5.csv`)

60 rows (same shape as T4). Key `rv32im_zicsr` rows (cycles / instret / CPI / hpm1,2,4,5,6,7):

| variant | benchmark | cycles | instret | cpi | hpm1 | hpm2 | hpm4 | hpm5 | hpm6 | hpm7 |
|---------|-----------|--------|---------|-----|------|------|------|------|------|------|
| Stall | dhrystone | 588045 | 243020 | 2.420 | 0 | 43509 | 118000 | 87018 | 43509 | 96503 |
| Stall | duremark | 2060586 | 921133 | 2.237 | 0 | 142033 | 383438 | 284066 | 142033 | 330135 |
| Stall | qrcode-table-L | 1489058 | 630122 | 2.363 | 92174 | 83410 | 386424 | 166820 | 83410 | 130082 |
| Stall | qrcode-table-M | 1505529 | 637716 | 2.361 | 92548 | 83770 | 390250 | 167540 | 83770 | 133679 |
| Stall | qrcode-table-H | 2448302 | 1023198 | 2.393 | 176936 | 134044 | 635155 | 268088 | 134044 | 210855 |
| Forward | dhrystone | 481545 | 243020 | 1.982 | 0 | 43509 | 11500 | 87018 | 43509 | 96503 |
| Forward | duremark | 1736373 | 921133 | 1.885 | 0 | 142033 | 59183 | 284066 | 142033 | 330135 |
| Forward | qrcode-table-L | 1145968 | 630122 | 1.819 | 92174 | 83410 | 43334 | 166820 | 83410 | 130082 |
| Forward | qrcode-table-M | 1158504 | 637716 | 1.817 | 92548 | 83770 | 43225 | 167540 | 83770 | 133679 |
| Forward | qrcode-table-H | 1882096 | 1023198 | 1.839 | 176936 | 134044 | 68949 | 268088 | 134044 | 210855 |
| EarlyBranch | dhrystone | 441042 | 243020 | 1.815 | 0 | 43509 | 35000 | 23009 | 43509 | 96503 |
| EarlyBranch | duremark | 1686780 | 921133 | 1.831 | 0 | 142033 | 163009 | 130619 | 142033 | 330135 |
| EarlyBranch | qrcode-table-L | 1117811 | 630122 | 1.774 | 92174 | 83410 | 106436 | 75559 | 83410 | 130082 |
| EarlyBranch | qrcode-table-M | 1130118 | 637716 | 1.772 | 92548 | 83770 | 106402 | 75975 | 83770 | 133679 |
| EarlyBranch | qrcode-table-H | 1842356 | 1023198 | 1.801 | 176936 | 134044 | 174400 | 122895 | 134044 | 210855 |

Vs T4: same `instret` on these builds, but T5 pays **hpm6/hpm7** for AXI I/D waits (see Q1).

---

## 5. Exercises explained (two examples)

### Exercise 5.3 (`Axi4LiteXbar` — write channel `w_known`)

- Bug symptom: interconnect / SocBus specs failed when AW and W needed to fire together.
- Fix idea: `w.ready` must follow whether the **write is known** (`w_known`), not “no write” (`w_none`). Otherwise W stalls forever while AW waits on W.
- After the change, unit bus + SocBus random traffic PASS (`build/t5-verify/02-unit-bus.log`).
- Related measured path (Q3 PUTC write, `build/t5-q3/putc.fst`):

| Cycle | High | Notes |
|-------|------|-------|
| 0 | `aw.valid`/`aw.ready`, `w.valid`/`w.ready`, `b.ready` | `b.valid=0` |
| 1 | device sees request (`MemPortSlave` regs) | AW/W ready low; `b.valid=0` |
| 2 | `b.valid`/`b.ready` | write completes |

### Exercise 5.6 / 5.7 (`Vga` — vertical wrap + pixel fetch)

- Wrap the visible/scan counters with **`VTotal`** (full frame including blanking), not `VVisible` alone; otherwise vertical timing never completes a frame correctly.
- Pixel fetch uses the documented shift/index APIs so framebuffer words land on the right lane; `check-vga` golden frames and `VGA_SHIFT=1` mutant then behave as required.
- Evidence: `check-vga` PASS on `vgatest`/`nyancat`; shift mutant must **differ** (`build/t5-verify/15-vga-qr.log` / shell).

### Extra bus evidence (Q2 `RAM_WAIT=1`)

From `build/t5-q2/hazards.fst`: D-master load AR→R gap **2** cycles with `w=1`. See [`notes/t5-q2.md`](https://github.com/dges5202/ca2026-mycpu/blob/main/notes/t5-q2.md).

---

## 6. Questions (predict first, push, then measure)

Commit log (`git log --format='%h %ad %s' -- notes/t5-q*.md`):

```text
2e0243b Mon Dec 14 07:47:54 2026 +0800 Add Q3 measurement for PUTC vs RAM stores
6a4fd47 Mon Dec 14 07:46:10 2026 +0800 Add Q3 prediction for PUTC vs RAM stores
ae32089 Mon Dec 14 06:06:08 2026 +0800 Add Q2 measurement and comparison
66d1e1a Mon Dec 14 06:03:20 2026 +0800 Add Q2 prediction for RAM wait states
25e4460 Mon Dec 14 04:07:53 2026 +0800 Add Q1 measurement and comparison
c7fe9db Mon Dec 14 04:05:54 2026 +0800 Add Q1 prediction for the T5 bus cost
```

### Q1. The price of the bus (`Stall` / `qrcode-table-M`)

- Prediction: [`c7fe9db`](https://github.com/dges5202/ca2026-mycpu/commit/c7fe9db) · Measurement: [`25e4460`](https://github.com/dges5202/ca2026-mycpu/commit/25e4460)
- Worksheet: [`notes/t5-q1.md`](https://github.com/dges5202/ca2026-mycpu/blob/main/notes/t5-q1.md)
- Bus-waves lesson: store waits **B** (+1 vs T4), load waits **R** (+1), taken branch pays +1 I-side fetch after redirect (`hpm6`).

| Field | Pred Stall | Meas Stall | Meas Forward |
|-------|------------|------------|--------------|
| `hpm_cycles` | 1509624 | **1505553** | 1158528 |
| CPI | 2.367 | **2.361** | 1.817 |
| `hpm6` | 83770 | **83770** | 83770 |
| `hpm7` | 133680 | **133679** | 133679 |
| `hpm4` | 394320 (≈T4) | **390250** | 43225 |

- `hpm6` exact; `hpm7` off by 1; `hpm4` lower because cycles that are both load-use and D-wait count as `hpm7`. Forward keeps the same absolute bus waits; lower CPI from smaller `hpm4`.

### Q2. Wait states (`RAM_WAIT=1`, Forward / `qrcode-table-L`)

- Prediction: [`66d1e1a`](https://github.com/dges5202/ca2026-mycpu/commit/66d1e1a) · Measurement: [`ae32089`](https://github.com/dges5202/ca2026-mycpu/commit/ae32089)
- Worksheet: [`notes/t5-q2.md`](https://github.com/dges5202/ca2026-mycpu/blob/main/notes/t5-q2.md)
- Waveform: `build/t5-q2/hazards.fst` — load AR→R gap **2** cycles with `w=1` (inherent +1 wait).

| Field | Baseline `w=0` | Pred `w=1` | Meas `w=1` |
|-------|----------------|------------|------------|
| `hpm_cycles` | 1145992 | 1906212 | **1725144** |
| CPI | 1.819 | 3.025 | **2.738** |
| `hpm6` | 83410 | ~713548 | **532483** |
| `hpm7` | 130082 | 260164 | **260164** (exact) |

- **hpm7** matched (+1 per retired load+store). **hpm6** over-predicted: not every retired instruction owns a counted I-wait ticket (overlap / partition / D-wait freezes).

### Q3. Device access (`PUTC` vs RAM)

- Prediction: [`6a4fd47`](https://github.com/dges5202/ca2026-mycpu/commit/6a4fd47) · Measurement: [`2e0243b`](https://github.com/dges5202/ca2026-mycpu/commit/2e0243b)
- Program: `software/programs/t5-q3-putc/main.S` (`sw` / `addi` / `bnez`, N=128)
- Worksheet: [`notes/t5-q3.md`](https://github.com/dges5202/ca2026-mycpu/blob/main/notes/t5-q3.md)
- Trace: `build/t5-q3/putc.fst`

| Variant | RAM pred / meas | PUTC pred / meas |
|---------|-----------------|------------------|
| Forward | 7 / **7** | 8 / **8** |
| Stall | 9 / **9** | 10 / **10** |

- PUTC − RAM = **+1** /store (`MemPortSlave` registered path vs `Axi4LiteRam`). VALID/READY sketch (pred): cycle0 AW/W fire; cycle1 device sees request, B still low; cycle2 `b.valid`/`b.ready` finish the write.

---

## 7. AI usage disclosure

- **Mode:** AI-assisted (**Cursor**) for harness runs, log packaging, HackMD drafting/sync, and formatting; student owns RTL blanks (5.1–5.8), `make review` answers, and Q1–Q3 **predictions** (pasted verbatim into `notes/t5-q*.md`).
- **Use log:**

| Task | Affected part | What AI produced / how handled | Decisions kept by student |
|------|---------------|--------------------------------|---------------------------|
| T5 | RTL bring-up (5.1–5.8) | Concept / debug (Xbar `w_known`, VGA `VTotal`, checker); student wrote blanks and review answers | Master, checker, xbar, RAM/ROM, MemPortSlave, VGA |
| T5 | Q1–Q3 | Copied student predictions **verbatim**; ran benches/sims only after prediction commits were pushed | All prediction text; Q3 loop structure (`sw`/`addi`/`bnez`) |
| T5 | Public logs + note | Packaged `build/t5-verify/` / `t5.csv` into this note | Evidence kept in note |
