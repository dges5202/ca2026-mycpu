# Task 3 (Zicsr / traps / CLINT / WFI) — development note

- Student ID: `Q36141105`
- Profile: `T3.Q2.TICK_DIVISOR=5` (from `make my-params`; **not** measured here yet)
- Fork: https://github.com/dges5202/ca2026-mycpu
- Worksheets (predictions — **leave blank until you write them**): `notes/t3-q1.md`, `t3-q2.md`, `t3-q3.md`
- HackMD: _(create when you paste this note)_

---

## 1. Process

1. Exercises **3.1–3.6**: `CsrFile` (wdata / writes / illegal, trap entry-return, irq request, handler_pc, counters) and `Clint` (mtime / mtimecmp / mtip).
2. Exercises **3.7–3.10**: `CPU` trap/commit, exception MuxCase, `take_interrupt` + `execute.io.valid`/`kill`, WFI `completes` / `wfi_waiting` / `wfi_mip`.
3. Compile fixes applied while testing: parentheses around `|` / `=/=` after `->` in MuxLookup; `Trap.LoadAccessFault`; `execute.io.valid := fetched && !take_interrupt`; `mip(Mei)` Int index (avoid 4-bit truncate).

---

## 2. Test logs

### Phase 1 (CSR / CLINT / ISS)

```text
sbt "csrTrap/testOnly mycpu.csrtrap.CsrSpec mycpu.csrtrap.TrapSpec
  mycpu.csrtrap.InterruptSpec mycpu.csrtrap.CounterSpec mycpu.csrtrap.ClintSpec
  mycpu.csrtrap.IssTrapSpec mycpu.csrtrap.IssEquivalenceSpec"

Total number of tests run: 82
Suites: completed 7, aborted 0
Tests: succeeded 82, failed 0, canceled 0, ignored 0, pending 0
All tests passed.
```

### Phase 2 (core traps / WFI)

```text
sbt "csrTrap/testOnly mycpu.csrtrap.T3TrapSpec mycpu.csrtrap.T3InterruptSpec
  mycpu.csrtrap.WfiSpec mycpu.csrtrap.T3CounterSpec mycpu.csrtrap.PreciseTrapSpec"

Total number of tests run: 24
Suites: completed 5, aborted 0
Tests: succeeded 24, failed 0, canceled 0, ignored 0, pending 0
All tests passed.
```

### `make test` (from `3-csr-trap/`)

```text
Total number of tests run: 141
Suites: completed 20, aborted 0
Tests: succeeded 141, failed 0, canceled 0, ignored 0, pending 0
All tests passed.
```

Includes riscv-tests excerpt from the same run:

```text
+ rv32ui: 40 of 40 passed
+ rv32um: 8 of 8 passed
+ t3mi: 9 of 9 passed
```

### Still to capture for the course HackMD

- [ ] `make test-riscv-tests` (+ four `MUTANT` runs that must fail)
- [ ] `make test-programs` / `make check-rv32emu` / `make cosim-programs` / `make check-uart`
- [ ] `make act4` → `../build/act4/run/mycpu-t3/summary.log`
- [ ] `make bench` → `../build/bench/t3.csv`
- [ ] `make bootcamp-patch` at repo root → `../build/bootcamp.patch`
- [ ] Two exercise walk-throughs (waveform or `+retire-log`), e.g. interrupt-on-div (3.9) / WFI wake (3.10)

---

## 3. Questions (handwritten — blank on purpose)

Do **not** fill until you predict first and push `notes/t3-q<m>.md`.

| Q | Parameter | Status |
|---|-----------|--------|
| Q1 | own irqtrap + PERIOD + division in loop | prediction file empty |
| Q2 | `TICK_DIVISOR=5` | prediction file empty — required before non-default runs |
| Q3 | own C + HPM partition | prediction file empty |

---

## 4. Status

- [x] Exercises 3.1–3.10 compile and `make test` (141) green
- [ ] Full submit checklist above (programs / act4 / bench / waves)
- [ ] `notes/t3-q1.md` … `t3-q3.md` predictions then measurements
- [ ] Course Google form / HackMD paste
