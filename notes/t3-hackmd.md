# Task 3 (Zicsr / traps / CLINT / WFI) — development note

- Student ID: `Q36141105`
- Profile: `T3.Q2.TICK_DIVISOR=5`; default sims use `DIV_LATENCY=34`, `TICK_DIVISOR=1`
- Fork: https://github.com/dges5202/ca2026-mycpu
- Worksheets: [`notes/t3-q1.md`](https://github.com/dges5202/ca2026-mycpu/blob/main/notes/t3-q1.md), [`t3-q2.md`](https://github.com/dges5202/ca2026-mycpu/blob/main/notes/t3-q2.md), [`t3-q3.md`](https://github.com/dges5202/ca2026-mycpu/blob/main/notes/t3-q3.md)
- HackMD: https://hackmd.io/@dges5202/arch2026-lab3-t3

---

## 1. Process

1. Exercises **3.1–3.6**: `CsrFile` (Zicsr / counters / inhibit) + `Clint` (mtime / mtimecmp / MTIP).
2. Exercises **3.7–3.10**: trap commit path, exception `MuxCase`, `take_interrupt` with `execute.io.valid` + `kill`, WFI (`wfi_waiting` / wake on mip).
3. Report programs: `irqtrap-div` (Q1), stock `irqtrap` / `perf` (Q2), `q3work` (Q3).

---

## 2. Test logs

### `make test` (from `3-csr-trap/`)

```text
Total number of tests run: 141
Suites: completed 20, aborted 0
Tests: succeeded 141, failed 0, canceled 0, ignored 0, pending 0
All tests passed.
```

riscv-tests excerpt from that run:

```text
+ rv32ui: 40 of 40 passed
+ rv32um: 8 of 8 passed
+ t3mi: 9 of 9 passed
```

### Phase splits (earlier)

- CSR / CLINT / ISS lockstep: **82** passed
- Core trap / WFI / precise: **24** passed

### Cosim at `TICK_DIVISOR=5` (Q2)

```text
PASS irqtrap / perf / ecall / user programs / quiz-* vs golden model
(irqtrap: 48269 records in 64233 cycles)
```

### Still optional for a fuller course note

- [ ] `make test-riscv-tests` + four `MUTANT` runs (must fail)
- [ ] `make test-programs` / `make check-rv32emu` / `make check-uart` / default `make cosim-programs`
- [ ] `make act4` → `build/act4/run/mycpu-t3/summary.log`
- [ ] `make bench` → `build/bench/t3.csv`
- [ ] `make bootcamp-patch`
- [ ] Extra waveform screenshots beyond retire-log excerpts in Q1

---

## 3. Questions

| Q | Pred → measure | Headline |
|---|----------------|----------|
| Q1 | `30cd110` → `259a9f6` | `irqtrap-div` PERIOD=800; mid-div lost **30**, restart **34**; `cycles−instret=104778` |
| Q2 | `e7a022c` → `7491c62` | pred ~51528; measured irqtrap **64233**; perf unchanged; cosim PASS |
| Q3 | this note | event2 pred **59** / meas **62**; partition OK; freeze+nop → mcycle/minstret **+1** |

### Q1 — Where does the timer land?

Program: `software/programs/irqtrap-div/` (`volatile` `/17` → real `divu`). Model: `DIV_LATENCY=34`, `TICK_DIVISOR=1`.

```text
cycles=145330 instret=40552 → cycles - instret = 104778
```

Three MTI takes (all `mepc=80000250` `divu`):

| # | take cycle | prior idle |
|---|------------|------------|
| 1 | **855** | **30** (mid-div) |
| 2 | **1694** | 34 |
| 3 | **2533** | 34 |

Interrupted division (IRQ1): lost **30**; after `mret`, restart **34** (retire at cycle **958**).

Whole-run partition:

| Bucket | Cycles |
|--------|--------|
| Divider busy (event 1) | **103220** |
| Trap taken (event 3 / also in 8) | **8** |
| WFI wait (event 8) | **1550** |
| Sum / `cycles−instret` | **104778** |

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

### 3.10 / Q1 — interrupt on `divu`

While `divu` stalls (`idle`), MTIP rises; take at instruction boundary with `mepc=divu`, `kill` abandons the divider; record shows `trap=80000007`. `mret` restarts the same `divu` for a full `idle 34`.

### 3.9 / Q1 — lost vs restart

Lost = prior `idle` length (30 or 34). Restart = full `DIV_LATENCY` again. Whole-run gap dominated by event-1 idles + WFI waits + 8 trap cycles.

---

## 5. Status

- [x] Exercises 3.1–3.10 + `make test` (141)
- [x] Q1–Q3 worksheets (prediction then measurement)
- [ ] Remaining optional logs above / Google form
