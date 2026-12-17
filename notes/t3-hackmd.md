# Task 3 (Zicsr / traps / CLINT / WFI) — development note

- Student ID: `Q36141105`
- Profile: `T3.Q2.TICK_DIVISOR=5`; default sims use `DIV_LATENCY=34`, `TICK_DIVISOR=1`
- Fork: https://github.com/dges5202/ca2026-mycpu
- Worksheets: [`notes/t3-q1.md`](https://github.com/dges5202/ca2026-mycpu/blob/main/notes/t3-q1.md), [`t3-q2.md`](https://github.com/dges5202/ca2026-mycpu/blob/main/notes/t3-q2.md), [`t3-q3.md`](https://github.com/dges5202/ca2026-mycpu/blob/main/notes/t3-q3.md)
- HackMD: https://hackmd.io/@dges5202/arch2026-lab3-t3
- Module 5 video: https://youtu.be/gmfDVWAw470
- RTL: [`49a6bb5`](https://github.com/dges5202/ca2026-mycpu/commit/49a6bb5); Q3: [`1ab3050`](https://github.com/dges5202/ca2026-mycpu/commit/1ab3050); this note: refresh after public logs

---

## 1. Process

1. Exercises **3.1–3.6**: `CsrFile` (Zicsr / counters / inhibit) + `Clint` (mtime / mtimecmp / MTIP).
2. Exercises **3.7–3.10**: trap commit path, exception `MuxCase`, `take_interrupt` with `execute.io.valid` + `kill`, WFI (`wfi_waiting` / wake on mip).
3. Report programs: `irqtrap-div` (Q1), stock `irqtrap` / `perf` (Q2), `q3work` (Q3).
4. Public logs + ACT4 + bench captured under `build/t3-logs/` (2026-12-07). Mid-div IRQ wave: `build/t3-q1/q1-irq.fst`.

---

## 2. Test logs

### Public logs refresh (**2026-12-17**, origin quiz `27c13e7`)

Raw capture under `build/t3-logs-refresh/`.

#### `make test-programs` (ARCH=`rv32im_zicsr`)

```text
PASS add (exit 0, 1 lines, cycles=573 instret=573)
PASS lw (exit 0, 1 lines, cycles=358 instret=358)
PASS beq (exit 0, 1 lines, cycles=214 instret=214)
PASS fibonacci (exit 0, 6 lines, cycles=2552643 instret=2552643)
PASS quicksort (exit 0, 2 lines, cycles=26153 instret=25609)
PASS sb (exit 0, 11 lines, cycles=14664 instret=10040)
PASS strings (exit 0, 9 lines, cycles=13605 instret=8573)
PASS muldiv (exit 0, 31 lines, cycles=176923 instret=92357)
PASS jit (exit 42, 1 lines, cycles=795 instret=795)
PASS qrcode (exit 0, 132 lines, cycles=3722192 instret=3215286)
PASS dhrystone (exit 0, 17 lines, cycles=276147 instret=272951)
PASS duremark (exit 0, 7 lines, cycles=945691 instret=940863)
PASS ecall (exit 0, 8 lines, cycles=4889 instret=4745)
PASS irqtrap (exit 0, 4 lines, cycles=35528 instret=31550)
PASS irqtrap-div (exit 0, 4 lines, cycles=145330 instret=40552)
PASS perf (exit 0, 4 lines, cycles=17028 instret=12846)
PASS q3work (exit 0, 4 lines, cycles=14903 instret=11639)
PASS quiz-arith (exit 0, 7 lines, cycles=3681560 instret=3401264)
PASS quiz-sine (exit 0, 5 lines, cycles=4844948 instret=4841820)
PASS quiz-nn (exit 0, 7 lines, cycles=4155764 instret=4147740)
PASS quiz-enc (exit 0, 11 lines, cycles=4413431 instret=4409691)
check-model (expected): PASS (21 programs, T3, rv32im_zicsr)
```

#### `make check-rv32emu` (user programs)

```text
PASS add (exit 0, a0 0, 1 lines, cycles=573 instret=573)
PASS lw (exit 0, a0 0, 1 lines, cycles=358 instret=358)
PASS beq (exit 0, a0 0, 1 lines, cycles=214 instret=214)
PASS fibonacci (exit 0, a0 0, 6 lines, cycles=2552643 instret=2552643)
PASS quicksort (exit 0, a0 0, 2 lines, cycles=26153 instret=25609)
PASS sb (exit 0, a0 0, 11 lines, cycles=14664 instret=10040)
PASS strings (exit 0, a0 0, 9 lines, cycles=13605 instret=8573)
PASS muldiv (exit 0, a0 0, 31 lines, cycles=176923 instret=92357)
PASS jit (exit 42, a0 42, 1 lines, cycles=795 instret=795)
PASS qrcode (exit 0, a0 0, 132 lines, cycles=3722192 instret=3215286)
PASS dhrystone (exit 0, a0 0, 17 lines, cycles=276147 instret=272951)
PASS duremark (exit 0, a0 0, 7 lines, cycles=945691 instret=940863)
PASS quiz-arith (exit 0, a0 0, 7 lines, cycles=3681560 instret=3401264)
PASS quiz-sine (exit 0, a0 0, 5 lines, cycles=4844948 instret=4841820)
PASS quiz-nn (exit 0, a0 0, 7 lines, cycles=4155764 instret=4147740)
PASS quiz-enc (exit 0, a0 0, 11 lines, cycles=4413431 instret=4409691)
check-model (rv32emu): PASS (16 programs, T3, rv32im_zicsr)
```

#### `make check-uart`

```text
PASS uart (console on the UART): 62 bytes echoed in order, cycles=16734 instret=16598
PASS uart (console on PUTC): 62 bytes echoed in order, cycles=11771 instret=11635
check-model (uart): PASS
```

#### `make cosim-programs`

```text
PASS quicksort: 25609 records in 26153 cycles (544 without a record) agree with the golden model, exit 0
PASS sb: 10040 records in 14664 cycles (4624 without a record) agree with the golden model, exit 0
PASS strings: 8573 records in 13605 cycles (5032 without a record) agree with the golden model, exit 0
PASS muldiv: 92357 records in 176923 cycles (84566 without a record) agree with the golden model, exit 0
PASS qrcode: 3215286 records in 3722192 cycles (506906 without a record) agree with the golden model, exit 0
PASS dhrystone: 272951 records in 276147 cycles (3196 without a record) agree with the golden model, exit 0
PASS duremark: 940863 records in 945691 cycles (4828 without a record) agree with the golden model, exit 0
PASS ecall: 4753 records in 4889 cycles (136 without a record) agree with the golden model, exit 0
PASS perf: 12846 records in 17028 cycles (4182 without a record) agree with the golden model, exit 0
PASS irqtrap: 31558 records in 35528 cycles (3970 without a record) agree with the golden model, exit 0
PASS quiz-arith: 3401264 records in 3681560 cycles (280296 without a record) agree with the golden model, exit 0
PASS quiz-sine: 4841820 records in 4844948 cycles (3128 without a record) agree with the golden model, exit 0
PASS quiz-nn: 4147740 records in 4155764 cycles (8024 without a record) agree with the golden model, exit 0
PASS quiz-enc: 4409691 records in 4413431 cycles (3740 without a record) agree with the golden model, exit 0
PASS fibonacci: 2552643 records in 2552643 cycles (0 without a record) agree with the golden model, exit 0
PASS jit: 795 records in 795 cycles (0 without a record) agree with the golden model, exit 42
```


### `make test` (from `3-csr-trap/`)

```text
Total number of tests run: 141
Suites: completed 20, aborted 0
Tests: succeeded 141, failed 0, canceled 0, ignored 0, pending 0
All tests passed.
```

(Measured **141**; task README still says “140” — use the run above.)

### `make test-riscv-tests`

```text
+ rv32ui: 40 of 40 passed
+ rv32um: 8 of 8 passed
+ t3mi: 9 of 9 passed
```

### MUTANT (`make test-riscv-tests MUTANT=…` — must fail)

| MUTANT | Result (must fail) |
|--------|--------------------|
| `sra` | rv32ui **37**/40, rv32um 8/8, t3mi 9/9 — FAIL |
| `no-sign-fix` | rv32ui 40/40, rv32um **6**/8, t3mi 9/9 — FAIL |
| `mtip-bit5` | rv32ui 40/40, rv32um 8/8, t3mi **7**/9 — FAIL |
| `mret-no-mpie` | rv32ui 40/40, rv32um 8/8, t3mi **7**/9 — FAIL |
| `no-illegal-csr` | rv32ui 40/40, rv32um 8/8, t3mi **8**/9 — FAIL |
| `csr-always-writes` | rv32ui **0**/40, rv32um **0**/8, t3mi **0**/9 — FAIL |
| `mtval-zero` | rv32ui 40/40, rv32um 8/8, t3mi **6**/9 — FAIL |

### `make test-programs`

```text
PASS add (exit 0, 1 lines, cycles=573 instret=573)
PASS lw (exit 0, 1 lines, cycles=358 instret=358)
PASS beq (exit 0, 1 lines, cycles=214 instret=214)
PASS fibonacci (exit 0, 6 lines, cycles=2552643 instret=2552643)
PASS quicksort (exit 0, 2 lines, cycles=26153 instret=25609)
PASS sb (exit 0, 11 lines, cycles=14664 instret=10040)
PASS strings (exit 0, 9 lines, cycles=13605 instret=8573)
PASS muldiv (exit 0, 31 lines, cycles=176923 instret=92357)
PASS jit (exit 42, 1 lines, cycles=795 instret=795)
PASS qrcode (exit 0, 132 lines, cycles=3722192 instret=3215286)
PASS dhrystone (exit 0, 17 lines, cycles=276147 instret=272951)
PASS duremark (exit 0, 7 lines, cycles=945691 instret=940863)
PASS ecall (exit 0, 8 lines, cycles=4889 instret=4745)
PASS irqtrap (exit 0, 4 lines, cycles=35528 instret=31550)
PASS irqtrap-div (exit 0, 4 lines, cycles=145330 instret=40552)
PASS perf (exit 0, 4 lines, cycles=17028 instret=12846)
PASS q3work (exit 0, 4 lines, cycles=14903 instret=11639)
FAIL quiz-* (stub-era capture; now implemented on `27c13e7` — see T1 refreshed PASS logs)
```

### `make check-rv32emu`

```text
check-model (rv32emu): PASS (16 programs, T3, rv32im_zicsr)
```

(User programs match emu; this capture is from the quiz-stub era. Quizzes PASS on T1 after `27c13e7` — see `notes/t1-hackmd.md`.)

### `make check-uart`

```text
PASS uart (console on the UART): 62 bytes echoed in order, cycles=16734 instret=16598
PASS uart (console on PUTC): 62 bytes echoed in order, cycles=11771 instret=11635
check-model (uart): PASS
```

### `make cosim-programs` (`TICK_DIVISOR=1`)

```text
PASS quicksort / sb / strings / muldiv / qrcode / dhrystone / duremark
PASS ecall: 4753 records in 4889 cycles
PASS perf: 12846 records in 17028 cycles
PASS irqtrap: 31558 records in 35528 cycles
PASS fibonacci / jit
PASS quiz-* (retire agree; stub-era nonzero exits — now exit 0 on T1 refresh)
```

### `make lint`

```text
LINT SimTop.sv: no warnings
```

### Cosim at `TICK_DIVISOR=5` (Q2)

```text
PASS irqtrap / perf / ecall / user programs / quiz-* vs golden model
(irqtrap: 48269 records in 64233 cycles)
```

### ACT4 (`make act4` → `build/act4/run/mycpu-t3/summary.log`)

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

### Benchmark CSV (`make bench` → `build/bench/t3.csv`)

Three configs: `div34-rv32i_zicsr`, `div34-rv32im_zicsr`, `div66-rv32im_zicsr`. Headline rv32im scores: Dhrystone **1170** DMIPS/MHz×1000; DureMark **21714**.

```csv
task,variant,arch,benchmark,cycles,instret,cpi,score,score_unit,run_cycles,run_instret,run_cpi,exit,hpm_cycles,hpm_instret,hpm1,hpm2,hpm3,hpm4,hpm5,hpm6,hpm7,hpm8
T3,div34,rv32i_zicsr,dhrystone,244521,244520,1.000,1163,DMIPS/MHz*1000,282004,282004,1.000,0,244541,244541,0,43509,0,0,0,0,0,0
T3,div34,rv32i_zicsr,duremark,1909733,1909832,1.000,10472,DureMark/MHz*1000,1946880,1946880,1.000,0,1909846,1909846,0,396716,0,0,0,0,0,0
T3,div34,rv32i_zicsr,qrcode-table-L,1071313,1071305,1.000,-,-,5594280,5594280,1.000,0,1071321,1071321,0,194121,0,0,0,0,0,0
T3,div34,rv32i_zicsr,qrcode-table-M,1061132,1061124,1.000,-,-,5594280,5594280,1.000,0,1061140,1061140,0,189879,0,0,0,0,0,0
T3,div34,rv32i_zicsr,qrcode-table-Q,1455950,1455942,1.000,-,-,5594280,5594280,1.000,0,1455958,1455958,0,266083,0,0,0,0,0,0
T3,div34,rv32i_zicsr,qrcode-table-H,1881637,1881629,1.000,-,-,5594280,5594280,1.000,0,1881645,1881645,0,348306,0,0,0,0,0,0
T3,div34,rv32i_zicsr,qrcode-bitwise-L,1136203,1136195,1.000,-,-,5976211,5976211,1.000,0,1136211,1136211,0,204077,0,0,0,0,0,0
T3,div34,rv32i_zicsr,qrcode-bitwise-M,1170103,1170095,1.000,-,-,5976211,5976211,1.000,0,1170111,1170111,0,206324,0,0,0,0,0,0
T3,div34,rv32i_zicsr,qrcode-bitwise-Q,1576482,1576474,1.000,-,-,5976211,5976211,1.000,0,1576490,1576490,0,284323,0,0,0,0,0,0
T3,div34,rv32i_zicsr,qrcode-bitwise-H,1972510,1972502,1.000,-,-,5976211,5976211,1.000,0,1972518,1972518,0,361340,0,0,0,0,0,0
T3,div34,rv32im_zicsr,dhrystone,243021,243020,1.000,1170,DMIPS/MHz*1000,276147,272951,1.012,0,243041,243041,0,43509,0,0,0,0,0,0
T3,div34,rv32im_zicsr,duremark,921034,921133,1.000,21714,DureMark/MHz*1000,945691,940863,1.005,0,921147,921147,0,142033,0,0,0,0,0,0
T3,div34,rv32im_zicsr,qrcode-table-L,722304,630122,1.146,-,-,3722192,3215286,1.158,0,722312,630138,92174,83410,0,0,0,0,0,0
T3,div34,rv32im_zicsr,qrcode-table-M,730272,637716,1.145,-,-,3722192,3215286,1.158,0,730280,637732,92548,83770,0,0,0,0,0,0
T3,div34,rv32im_zicsr,qrcode-table-Q,959318,825486,1.162,-,-,3722192,3215286,1.158,0,959326,825502,133824,108706,0,0,0,0,0,0
T3,div34,rv32im_zicsr,qrcode-table-H,1200142,1023198,1.173,-,-,3722192,3215286,1.158,0,1200150,1023214,176936,134044,0,0,0,0,0,0
T3,div34,rv32im_zicsr,qrcode-bitwise-L,787185,695003,1.133,-,-,4104258,3597148,1.141,0,787193,695019,92174,93366,0,0,0,0,0,0
T3,div34,rv32im_zicsr,qrcode-bitwise-M,839234,746678,1.124,-,-,4104258,3597148,1.141,0,839242,746694,92548,100215,0,0,0,0,0,0
T3,div34,rv32im_zicsr,qrcode-bitwise-Q,1079845,946013,1.141,-,-,4104258,3597148,1.141,0,1079853,946029,133824,126946,0,0,0,0,0,0
T3,div34,rv32im_zicsr,qrcode-bitwise-H,1291019,1114075,1.159,-,-,4104258,3597148,1.141,0,1291027,1114091,176936,147078,0,0,0,0,0,0
T3,div66,rv32im_zicsr,dhrystone,243021,243020,1.000,1170,DMIPS/MHz*1000,279155,272951,1.023,0,243041,243041,0,43509,0,0,0,0,0,0
T3,div66,rv32im_zicsr,duremark,921034,921133,1.000,21714,DureMark/MHz*1000,950235,940863,1.010,0,921147,921147,0,142033,0,0,0,0,0,0
T3,div66,rv32im_zicsr,qrcode-table-L,809056,630122,1.284,-,-,4199896,3215374,1.306,0,809064,630138,178926,83410,0,0,0,0,0,0
T3,div66,rv32im_zicsr,qrcode-table-M,817376,637716,1.282,-,-,4199896,3215374,1.306,0,817384,637732,179652,83770,0,0,0,0,0,0
T3,div66,rv32im_zicsr,qrcode-table-Q,1085270,825486,1.315,-,-,4199896,3215374,1.306,0,1085278,825502,259776,108706,0,0,0,0,0,0
T3,div66,rv32im_zicsr,qrcode-table-H,1366670,1023198,1.336,-,-,4199896,3215374,1.306,0,1366678,1023214,343464,134044,0,0,0,0,0,0
T3,div66,rv32im_zicsr,qrcode-bitwise-L,873937,695003,1.257,-,-,4581846,3597192,1.274,0,873945,695019,178926,93366,0,0,0,0,0,0
T3,div66,rv32im_zicsr,qrcode-bitwise-M,926338,746678,1.241,-,-,4581846,3597192,1.274,0,926346,746694,179652,100215,0,0,0,0,0,0
T3,div66,rv32im_zicsr,qrcode-bitwise-Q,1205797,946013,1.275,-,-,4581846,3597192,1.274,0,1205805,946029,259776,126946,0,0,0,0,0,0
T3,div66,rv32im_zicsr,qrcode-bitwise-H,1457547,1114075,1.308,-,-,4581846,3597192,1.274,0,1457555,1114091,343464,147078,0,0,0,0,0,0
```

### Bootcamp patch

`make bootcamp-patch` → `build/bootcamp.patch` (7 files vs pin `1fdc4d1b0071`; regenerated 2026-12-14, 156 lines). Submit the file with Module 5 video on the course form (not pasted here).

---

## 3. Questions

| Q | Pred → measure (git) | Headline |
|---|----------------------|----------|
| Q1 | `4fe1d0c` → `74ebab0` | `irqtrap-div` PERIOD=800; mid-div lost **30**, restart **34**; `cycles−instret=104778` |
| Q2 | `f403e28` → `facb56b` | pred ~51528; measured irqtrap **64233**; perf unchanged; cosim PASS |
| Q3 | `1ab3050` (pred+meas **same commit** — process miss; not rewritten) | event2 pred **59** / meas **62**; partition OK; freeze+nop → mcycle/minstret **+1** |

### Q1 — Where does the timer land?

Program: `software/programs/irqtrap-div/` (`volatile` `/17` → real `divu`). Model: `DIV_LATENCY=34`, `TICK_DIVISOR=1`.

```text
cycles=145330 instret=40552 → cycles - instret = 104778
```

Three MTI takes (all `mepc=80000250` `divu`):

| # | take cycle (Q1 convention) | prior idle |
|---|----------------------------|------------|
| 1 | **855** | **30** (mid-div) |
| 2 | **1694** | 34 |
| 3 | **2533** | 34 |

Cycle numbering: Q1 worksheet / retire walk use **855** as the take cycle after `idle 30` from ~825. FST `take_interrupt↑` is at t=5913 ≈ **854.5**; trap CSRs (`mepc`/`mcause`) update one half-cycle later ≈855.5. `mret↑` ≈922.5; retire-log `mret` line is often labeled **924**. Same edges, half-cycle / idle-boundary off-by-one — not two different stories.

Interrupted division (IRQ1): lost **30**; after `mret`, restart **34** (retire at cycle **958**).

Whole-run partition (`mcycle−minstret = hpm1+hpm4+…+hpm8`; events **2** and **3** are **outside** that identity):

| Bucket | Cycles | Notes |
|--------|--------|-------|
| Divider busy (**event 1** → hpm3) | **103220** | in the partition sum |
| Trap-taken cycles counted in **event 8** / hpm10 | **8** | also visible on event-3 counter, but **not added twice** into `cycles−instret` |
| WFI wait (**event 8**) | **1550** | same hpm10 bucket |
| Sum / `cycles−instret` | **104778** | |

### Q2 — The tick divisor

`T3.Q2.TICK_DIVISOR=5`. Baseline at TICK=1: irqtrap **35528** / 31550; perf **17028** / 12846.

| | TICK=1 | Pred TICK=5 | Meas TICK=5 |
|--|--------|-------------|-------------|
| irqtrap cycles | 35528 | ~51528 | **64233** |
| irqtrap instret | 31550 | ~same | **48261** (grew) |
| perf | 17028 | same | **17028** |

Prediction under-shot: post-checksum `while (ticks < TICKS)` busy-waits, so slower mtime adds spin `instret`; WFI waits also stretch. Cosim with `TICK_DIVISOR=5` **PASS** (same divisor on golden).

### Q3 — Counters around your own code

Program: `software/programs/q3work/` (perf harness, `work()`: 40 iters, `volatile` DIVU by 3, odd/even branch). `MANIFEST`: `q3work privileged T3`.

Counted window (with `nop` before final freeze):

| Counter | Value |
|---------|-------|
| mcycle / minstret | **1863** / **503** |
| event 1 (divider) | **1360** |
| event 2 (taken br/jmp) | **62** (pred **59**) |
| event 3–8 | **0** |

Partition: `1863 − 503 = 1360 = event1`. Moving freeze one instruction later: mcycle/minstret **+1**, events unchanged.

---

## 4. Two exercises (retire-log walk)

Evidence: `build/t3-q1/q1.retire` from `irqtrap-div` (`DIV_LATENCY=34`, `TICK_DIVISOR=1`). Cycle numbers below match [`notes/t3-q1.md`](https://github.com/dges5202/ca2026-mycpu/blob/main/notes/t3-q1.md) and the Q1 table above (first MTI take **855**; FST half-cycle note in §3 Q1).

### 3.10 / Q1 — interrupt on `divu` (precise take + kill)

**Contract (own words):** a timer interrupt is taken only at an instruction boundary; `mepc` points at the interrupted instruction; in-flight multi-cycle work is abandoned (`kill`) so it is not half-committed.

**Retire-log excerpt (IRQ #1, mid-`divu`):**

```text
# just before: last retired ALU ahead of the stalled divu
pc=8000024c  ...  next=80000250
idle 30
# take: trap record on the divu PC (inst field cleared in this log line)
pc=80000250  trap=80000007  mip=00000080  next=80000044   # cycle ~855
# handler entry (mtvec) …
pc=80000044  …
…
pc=800000d0  inst=30200073  next=80000250                 # mret → mepc
idle 34
pc=80000250  inst=02e7d6b3  rd=13 val=0d8ea73e            # divu finally retires (~958)
```

**Cycle walk:**

| Cycle (approx) | What happens | Signals / log fields |
|----------------|--------------|----------------------|
| 825→854 | `divu @ 80000250` in execute stall | `idle 30` (not yet full 34) |
| **855** | MTIP taken | `trap=80000007`, `mip=0x80`, `mepc`=`80000250`, jump to handler |
| 856… | handler runs | stores / CSR ops; divider **not** completing the abandoned op |
| **924** | `mret` | `next=80000250` restores PC |
| 925→958 | same `divu` restarts | `idle 34` then retire with result |

If `take_interrupt` ignored `execute.io.valid` / failed to `kill`, you would see a completed `divu` retire before the trap, a wrong `mepc`, or a missing restart stall — `PreciseTrapSpec` / cosim would fail first.

**Waveform (own run):**

```bash
# capture (from 3-csr-trap/); window covers first MTI on divu
make sim ELF=../build/t3-q1/sw/mycpu/rv32im_zicsr/irqtrap-div.elf \
  SIM_ARGS='+trace=../build/t3-q1/q1-irq.fst +trace-start=820 +max-cycles=1000'

# open GTKWave already zoomed to take/mret (for screenshot)
./notes/gtkwave/open-q1-irq.sh

# optional CLI edges (no GUI)
python3 notes/gtkwave/dump-fst-timeline.py build/t3-q1/q1-irq.fst \
  --compact --from-cycle 820 --to-cycle 960
```

Markers: **A = take** (t=5913 ≈ cyc 855), **B = mret** (t=6049 ≈ cyc 924). Zoom 5844–6124.

| FST edge | t (ps) | cycle≈ | Meaning |
|----------|--------|--------|---------|
| `div_busy`↑ | 5853 | 824.5 | `divu @ 80000250` starts (lost idle begins) |
| `take_interrupt`↑ / `mtip` / `mip=0x80` | 5913 | **854.5 ≈ 855** | mid-div MTI; `div_count≈0x1c` (~28) then kill |
| `mepc=80000250` / `mcause=80000007` | 5915 | 855.5 | trap CSRs written; divider `state→0` |
| `mret`↑ | 6049 | **922.5 ≈ 923/924** | return to `80000250` |
| `div_busy`↑ (restart) | 6051 | 923.5 | full `idle 34` restart |
| `div_busy`↓ / `ex_done` | 6119 | 957.5 | restarted `divu` completes (~958 retire) |

![mid-div MTI @ take/mret](https://hackmd.io/_uploads/HJjS0Kmgmx.png)

Useful signals: `mtimecmp` / `mtip` / `mip` / `take_interrupt` / `io_status_divider_busy` / `divider.count` / `mepc` / `mcause` / `mret`. Stamp in the FST header includes `id=Q36141105` and HEAD.

### 3.9 / Q1 — lost vs restart cycles

**Contract (own words):** killing a division drops the cycles already spent (`lost`); after `mret` the same instruction pays the full divider latency again (`restart`).

| Quantity | Value in this run | How read from the log |
|----------|-------------------|------------------------|
| Lost | **30** | length of `idle` immediately before the trap on `divu` |
| Restart | **34** | `idle 34` after `mret` before `divu` retires (`DIV_LATENCY`) |
| Full complete (no IRQ) | 34 | same as restart |

Whole-run `cycles − instret = 104778` is mostly event-1 divider idles (**103220**), plus WFI waits (**1550**) and 8 trap-record cycles — see Q1 table.

---

## 5. AI-use disclosure

- **Mode:** AI-assisted (**Cursor** and **Claude**) for test harness runs, log packaging, HackMD sync, review punch-lists, and screenshot workflow; student owns blanks, trap/WFI design choices, and Q predictions.
- **Use log:**

| Task | Affected part | What AI produced / how handled | Decisions kept by student |
|------|---------------|--------------------------------|---------------------------|
| T3 | RTL bring-up | Concept / debug discussion; student wrote blanks | CSR / CLINT / take_interrupt / WFI |
| T3 | Q1–Q3 | Copied student prediction files **verbatim** into the note (no AI edits to pred text); ran measure sims | Predictions, PERIOD, q3work loop |
| T3 | public logs + note | Ran make targets; filled log tables; Claude review called out Q3 same-commit miss | Which evidence to keep; honesty note on Q3 |
