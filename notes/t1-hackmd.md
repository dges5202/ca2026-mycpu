# Task 1 (single-cycle) — development note

- Student ID: `Q36141105`
- Fork: https://github.com/dges5202/ca2026-mycpu
- HackMD: https://hackmd.io/@dges5202/arch2026-lab3-t1
- Note HEAD (core + Q done): [`e47a5f5`](https://github.com/dges5202/ca2026-mycpu/commit/e47a5f5); this note text: [`53e1a02`](https://github.com/dges5202/ca2026-mycpu/commit/53e1a02)
- Module 5 video: https://youtu.be/gmfDVWAw470
- Live status matrix (local only): `notes/00-progress.md` — not duplicated here.

This note records how T1 was brought up, the public checks, two exercise walk-throughs with retire-log evidence, the three report questions, and the bench CSV. (`make test` measured **60** tests here; the task README’s older “54” count is stale.)

---

## 1. Process (what happened, in order)

1. Bootcamp Module 5 pieces (`Alu`, `DecodeRows`, `BranchUnit`, `LoadExtend`, …) were finished enough for `check-bootcamp` / T1 emit.
2. T1 blanks were filled in the single-cycle stages: fetch next-PC, decode (`fence.i` / legality / kinds), execute redirects, memory lanes + request/`done`, write-back, halt causes, retire record; find-the-bug items in decode / DataBus were fixed while running specs.
3. `make -C 1-single-cycle test` was run to green: **60 tests, 0 failed**.
4. Report questions Q1–Q3: predictions committed and pushed first where required, then measurements in later commits (see §5 and `git log` below).
5. Public logs + mutants + bench refreshed **2026-12-07** (`build/t1-logs/`).

Pinned sources (examples):

- Execute redirects: [`Execute.scala` @ `e47a5f5`](https://github.com/dges5202/ca2026-mycpu/blob/e47a5f5/1-single-cycle/src/main/scala/mycpu/singlecycle/Execute.scala)
- Memory access: [`MemoryAccess.scala` @ `e47a5f5`](https://github.com/dges5202/ca2026-mycpu/blob/e47a5f5/1-single-cycle/src/main/scala/mycpu/singlecycle/MemoryAccess.scala)
- DataBus: [`DataBus.scala` @ `e47a5f5`](https://github.com/dges5202/ca2026-mycpu/blob/e47a5f5/1-single-cycle/src/main/scala/mycpu/singlecycle/DataBus.scala)

---

## 2. Test logs

### `make test` (from `1-single-cycle/`)

```text
Total number of tests run: 60
Suites: completed 14, aborted 0
Tests: succeeded 60, failed 0, canceled 0, ignored 0, pending 0
All tests passed.
```

### `make test-riscv-tests`

```text
+ rv32ui: 40 of 40 passed
```

### MUTANT (`make test-riscv-tests MUTANT=…` — must fail)

| MUTANT | Result (must fail) |
|--------|--------------------|
| `sra` | rv32ui **37**/40 — FAIL |
| `unsigned-cmp` | rv32ui **36**/40 — FAIL |
| `lui-bit31` | rv32ui **10**/40 — FAIL |
| `load-unsigned` | rv32ui **34**/40 — FAIL |
| `store-word` | rv32ui **36**/40 — FAIL |

### `make test-programs`

Re-run **2026-12-16** after quiz `routines.S` on origin `27c13e7` (log: `build/t1-logs-quiz-refresh/03-test-programs.log`; `make test-programs -o software` because the T1 `software` umbrella still tries to assemble `q3-minstret` without Zicsr).

```text
PASS add (exit 0, 1 lines, cycles=570 instret=570)
PASS lw (exit 0, 1 lines, cycles=355 instret=355)
PASS beq (exit 0, 1 lines, cycles=211 instret=211)
PASS fibonacci (exit 0, 6 lines, cycles=2554443 instret=2554443)
PASS quicksort (exit 0, 2 lines, cycles=31237 instret=31237)
PASS sb (exit 0, 11 lines, cycles=22097 instret=22097)
PASS strings (exit 0, 9 lines, cycles=33624 instret=33624)
PASS muldiv (exit 0, 31 lines, cycles=578296 instret=578296)
PASS jit (exit 42, 1 lines, cycles=932 instret=932)
PASS qrcode (exit 0, 132 lines, cycles=5569372 instret=5569372)
PASS dhrystone (exit 0, 17 lines, cycles=276699 instret=276699)
PASS duremark (exit 0, 7 lines, cycles=1940413 instret=1940413)
PASS quiz-arith (exit 0, 7 lines, cycles=6176963 instret=6176963)
PASS quiz-sine (exit 0, 5 lines, cycles=6606396 instret=6606396)
PASS quiz-nn (exit 0, 7 lines, cycles=5993211 instret=5993211)
PASS quiz-enc (exit 0, 11 lines, cycles=5854971 instret=5854971)
check-model (expected): PASS (16 programs, T1, rv32i)
```


### `make check-rv32emu`

Re-run **2026-12-16** with rebuilt `PLATFORM=rv32emu` quiz ELFs (`build/t1-logs-quiz-refresh/04-check-rv32emu.log`).

```text
PASS add (exit 0, a0 0, 1 lines, cycles=570 instret=570)
PASS lw (exit 0, a0 0, 1 lines, cycles=355 instret=355)
PASS beq (exit 0, a0 0, 1 lines, cycles=211 instret=211)
PASS fibonacci (exit 0, a0 0, 6 lines, cycles=2554443 instret=2554443)
PASS quicksort (exit 0, a0 0, 2 lines, cycles=31237 instret=31237)
PASS sb (exit 0, a0 0, 11 lines, cycles=22097 instret=22097)
PASS strings (exit 0, a0 0, 9 lines, cycles=33624 instret=33624)
PASS muldiv (exit 0, a0 0, 31 lines, cycles=578296 instret=578296)
PASS jit (exit 42, a0 42, 1 lines, cycles=932 instret=932)
PASS qrcode (exit 0, a0 0, 132 lines, cycles=5569372 instret=5569372)
PASS dhrystone (exit 0, a0 0, 17 lines, cycles=276699 instret=276699)
PASS duremark (exit 0, a0 0, 7 lines, cycles=1940413 instret=1940413)
PASS quiz-arith (exit 0, a0 0, 7 lines, cycles=6176963 instret=6176963)
PASS quiz-sine (exit 0, a0 0, 5 lines, cycles=6606396 instret=6606396)
PASS quiz-nn (exit 0, a0 0, 7 lines, cycles=5993211 instret=5993211)
PASS quiz-enc (exit 0, a0 0, 11 lines, cycles=5854971 instret=5854971)
check-model (rv32emu): PASS (16 programs, T1, rv32i)
```


### `make check-uart`

```text
PASS uart (console on the UART): 62 bytes echoed in order, cycles=16734 instret=16734
PASS uart (console on PUTC): 62 bytes echoed in order, cycles=11791 instret=11791
check-model (uart): PASS
```

### `make cosim-programs`

Re-run **2026-12-16** (`COSIM_PROGRAMS='fibonacci quicksort sb strings jit quiz-arith quiz-sine quiz-nn quiz-enc'`, `-o software`; log: `build/t1-logs-quiz-refresh/05-cosim-programs.log`).

```text
PASS fibonacci: 2554443 records in 2554443 cycles (0 without a record) agree with the golden model, exit 0
PASS quicksort: 31237 records in 31237 cycles (0 without a record) agree with the golden model, exit 0
PASS sb: 22097 records in 22097 cycles (0 without a record) agree with the golden model, exit 0
PASS strings: 33624 records in 33624 cycles (0 without a record) agree with the golden model, exit 0
PASS jit: 932 records in 932 cycles (0 without a record) agree with the golden model, exit 42
PASS quiz-arith: 6176963 records in 6176963 cycles (0 without a record) agree with the golden model, exit 0
PASS quiz-sine: 6606396 records in 6606396 cycles (0 without a record) agree with the golden model, exit 0
PASS quiz-nn: 5993211 records in 5993211 cycles (0 without a record) agree with the golden model, exit 0
PASS quiz-enc: 5854971 records in 5854971 cycles (0 without a record) agree with the golden model, exit 0
```


### Bootcamp patch (`make bootcamp-patch` → `build/bootcamp.patch`)

Against pinned bootcamp `1fdc4d1b0071` (7 Module 5 exercise files: Alu, BranchUnit, DecodeRows, Forward, LoadExtend, PipelineFlush, UartTx). Regenerated **2026-12-14** (`make bootcamp-patch`; 156 lines). Submit the **file** on the Google form with the Module 5 video (https://youtu.be/gmfDVWAw470) — this note only points at it (no full paste).

### Benchmark CSV (`make bench` → `build/bench/t1.csv`)

Headline: Dhrystone **1163** DMIPS/MHz×1000; DureMark **10472**. Timed CPI ≈ 1.000.

```csv
task,variant,arch,benchmark,cycles,instret,cpi,score,score_unit,run_cycles,run_instret,run_cpi,exit
T1,single-cycle,rv32i,dhrystone,244583,244582,1.000,1163,DMIPS/MHz*1000,276699,276699,1.000,0
T1,single-cycle,rv32i,duremark,1909742,1909844,1.000,10472,DureMark/MHz*1000,1940413,1940413,1.000,0
T1,single-cycle,rv32i,qrcode-table-L,1071315,1071306,1.000,-,-,5569372,5569372,1.000,0
T1,single-cycle,rv32i,qrcode-table-M,1061134,1061125,1.000,-,-,5569372,5569372,1.000,0
T1,single-cycle,rv32i,qrcode-table-Q,1455952,1455943,1.000,-,-,5569372,5569372,1.000,0
T1,single-cycle,rv32i,qrcode-table-H,1881639,1881630,1.000,-,-,5569372,5569372,1.000,0
T1,single-cycle,rv32i,qrcode-bitwise-L,1136205,1136196,1.000,-,-,5951223,5951223,1.000,0
T1,single-cycle,rv32i,qrcode-bitwise-M,1170105,1170096,1.000,-,-,5951223,5951223,1.000,0
T1,single-cycle,rv32i,qrcode-bitwise-Q,1576484,1576475,1.000,-,-,5951223,5951223,1.000,0
T1,single-cycle,rv32i,qrcode-bitwise-H,1972512,1972503,1.000,-,-,5951223,5951223,1.000,0
```

---

## 3. Two exercises explained (with evidence)

### 3.0 Exercise 1.3 — find the bug: what an instruction does with `rd`

**Contract (own words):** `rd_write` is true only for instructions that write `rd`; `rd_source` then says whether the value is ALU, load data, or the link address. Encodings with no `rd` must not write.

**Bug (planted code):** `rd_source` treated only `jal` as `RdSource.Link`. A `jalr` still set `rd_write`, but `rd_source` fell through to **`RdSource.Alu`**, so write-back would take the ALU result instead of `pc+4`.

**How it showed up:** `T1DecodeSpec` (`JALR` expects `rd_source = Link`) fails first while the planted line remains. Cosim / programs that use `jalr` to save a return address then disagree on `rd` (e.g. `ra`) against the golden model. Commit `432aaca` records the fix with the two planted bugs.

**Retire-log after the fix** (link write on `jal`, return on `jalr`). Honesty: the excerpt below was taken from `build/t3-q1/q1.retire` (a Task 3 IRQ run), not a dedicated T1-only retire capture; it still shows the same `jal`/`jalr` link/`rd` behaviour on this decode path:

```text
pc=8000002c inst=285010ef next=80001ab0 rd=1 val=80000030   # jal: ra <- pc+4
…
pc=80001abc inst=00008067 next=80000030 rd=0 val=00000000   # jalr x0, …: return, no rd write
```

If `jal`/`jalr` used `RdSource.Alu`, `rd=1` would not be `pc+4` and cosim would mismatch on `ra` before any later call returns.

**Fix** ([`InstructionDecode.scala` @ `e47a5f5`](https://github.com/dges5202/ca2026-mycpu/blob/e47a5f5/1-single-cycle/src/main/scala/mycpu/singlecycle/InstructionDecode.scala)):

```scala
d.rd_write  := is_kind(Kind.Alu) || d.load || d.jal || d.jalr
d.rd_source := Mux(d.load, RdSource.Load, Mux(d.jal || d.jalr, RdSource.Link, RdSource.Alu))
```

**Why right:** both `jal` and `jalr` write the link; `rd_source` must name `Link` whenever `rd_write` comes from a jump. After the fix, `T1DecodeSpec` / full `make test` (60) pass.

### 3.1 Exercise 1.4 — control transfer / redirect (contract)

**Contract (own words):** `redirect.valid` is high only when the instruction at `pc` really passes control to `redirect.bits`. JAL/JALR always transfer; a branch transfers only if taken. A misaligned target raises instruction-address-misaligned (`target_misaligned`) and must **not** redirect.

**Design decision in code** ([`Execute.scala`](https://github.com/dges5202/ca2026-mycpu/blob/e47a5f5/1-single-cycle/src/main/scala/mycpu/singlecycle/Execute.scala)):

```scala
transfers := d.jal || d.jalr || (d.branch && branch_unit.io.taken)
io.redirect.bits := Mux(d.jalr, (io.alu_result >> 1) << 1, io.alu_result)
io.target_misaligned := transfers && (io.redirect.bits(1, 0) =/= 0.U)
io.redirect.valid    := transfers && !io.target_misaligned
```

- `transfers` = ISA wants a control transfer this cycle.
- JALR clears bit 0 of the target.
- Misaligned target → exception path, `redirect.valid` stays low.

**Evidence:**

- Suite: `HaltSpec` / execute suites require a misaligned jump/branch to halt with Misaligned **without** taking `redirect` (so `redirect.valid` must stay low when `target_misaligned`). Public `make test` (60) includes those suites.
- Retire-log (taken control transfer): a `jal` line shows `next=` equal to the jump target and `rd=1` holding the link (excerpt under §3.0; same honesty note: T3-captured retire, not a fresh T1-only dump). A misaligned case does not appear as a clean `next=` redirect in a healthy run — it shows as halt cause Misaligned in the suite / sim halt line instead. This note still lacks a pasted T1-native cycle-by-cycle walk of a misaligned redirect.

### 3.2 Exercise 1.7 — find the bug: DataBus when a device is busy

**Contract (own words):** a hit routes `req`/`resp` to exactly that device; an unmapped address answers at once with `error` and touches no device. While a mapped device holds (`resp.valid=0`), the core must see **that** hold — not a fake completion.

**Honesty (1.7):** this write-up cites the planted line and `DecodeMapSpec` / suite behaviour; it does not paste a student-owned T1 retire-log or Surfer screenshot of the busy-device hold.

**Planted bug** (pre-fix in `DataBus.scala`, hit path):

```scala
io.core.resp.valid := io.core.req.valid   // WRONG: ignores the device
```

So any cycle with `req.valid` looked answered even if UART/RAM still had `resp.valid=0` (FIFO full / multi-cycle). Commit `432aaca` describes this as “the answer that the data bus passes to the processor while a device is busy.”

**How it showed up:** `DecodeMapSpec` — *“pass on a device that makes the core wait”* — pokes UART `resp.valid=false` while the request hits UART; with the bug, `core.resp.valid` stays **true** and the wait test fails. Cosim then disagrees on programs that stall on `TXDATA`.

**Fix:**

```scala
io.core.resp.valid := Mux1H(select, io.devices.map(_.resp.valid))
```

**Why right:** on a hit, ready/valid/rdata/error all come from the selected device in the same cycle.

### 3.3 Unmapped path + Q2 BadAddress (same DataBus, `.otherwise`)

Unmapped still uses the `.otherwise` arm (`error=true`, no device `req.valid`). Q2 (`RAM_BYTES=65536`, `quicksort.elf`, `+retire-log`) exercises that arm end-to-end:

```text
sim: halted: cause=5 (bad-address) pc=0x80000194 cycles=820 instret=819
pc=80000190 ... rd=2 val=803fffe0
pc=80000194 ... mem=- ... halt=5
```

1. `addi` sets `sp` to **`0x803fffe0`** (near linker `__stack_top=0x80400000`), outside 64 KiB RAM.
2. `sw` targets **`0x803ffff4`** — no DataBus window → immediate error → halt **BadAddress (5)**, `mem=-`.
3. Non-RTL demo fix: `LENGTH=64K` + smaller stack → `cycles=31237` quicksort OK.

This is **1.6/1.7 integration evidence** for unmapped addresses; the planted line itself was the busy-hit mux above.

**Retire-log walk:** after the `addi` that sets `sp`, the next retired line is the faulting `sw` at `pc=80000194` with `halt=5` and `mem=-` — no store record — so the core never completed a device handshake on that address. The prior line’s `rd=2 val=803fffe0` is the stack pointer that made `__stack_top`-relative stores land past 64 KiB RAM. (Busy-hit planted bug itself is caught by `DecodeMapSpec` as above; this log is the unmapped `.otherwise` path of the same DataBus.)

---

## 4. Report questions Q1–Q3

Prediction / measurement files in the fork:

| file | role | commits (date) |
|------|------|----------------|
| [`notes/t1-q1.md`](https://github.com/dges5202/ca2026-mycpu/blob/e47a5f5/notes/t1-q1.md) | Q1 | pred `0531206` 2026-12-03; measure+divider16 pred `1974cb2`; finish `6db171e` |
| [`notes/t1-q2.md`](https://github.com/dges5202/ca2026-mycpu/blob/e47a5f5/notes/t1-q2.md) | Q2 | pred `a114889` 2026-12-03; measure `5160a3d` |
| [`notes/t1-q3.md`](https://github.com/dges5202/ca2026-mycpu/blob/e47a5f5/notes/t1-q3.md) | Q3 | measure `e47a5f5` 2026-12-03 |

```text
git log --format='%h %ad %s' --date=short -- notes/
```

### Q1 — UART as console (`UART_DIVIDER=43`)

**Prediction (student text, before measure; do not edit):** wait yes via `uart_putc` busy-wait on `UART_STATUS_TX_READY`; estimate ~10×43 cycles per character. Second divider chosen later: 16 → predict total **62424**.

**Measurement:**

| build | cycles | instret |
|-------|-------:|--------:|
| SimCtrl baseline (`strings`) | 33624 | 33624 |
| UART console, divider **43** | **110699** | **110699** |
| UART console, divider **16** | **56421** | **56421** |

Commands (43):

```text
make verilator UART_DIVIDER=43
make -C ../software strings CONSOLE_UART=1 BUILD=../build/uart
make sim UART_DIVIDER=43 ELF=../build/uart/sw/mycpu/rv32i/strings.elf
```

- Extra vs baseline at 43: **+77075** cycles and instret.
- `cycles == instret` → core does **not** multi-cycle-stall for UART; software spin still retires. Prediction “will wait” matches busy-wait; the equality shows wait is not a pipeline stall.
- Divider 16 prediction 62424 vs measured 56421 (over by 6003); still `cycles == instret`.
- No-STATUS TXDATA: hardware hold when FIFO full → cycles can grow while instret grows less (stall-like).
- Every character printed depends on store lanes / wait-for-resp / DataBus (1.5–1.7).

### Q2 — smaller RAM (`RAM_BYTES=65536`)

**Prediction (student text):** fault; address written as `0x80000000+4MB=0x410000`; reason stack top from `link.ld` outside `0x80000000+65536`.

**Measurement:** fault confirmed, but faulting store address observed as **`0x803ffff4`** (see §3.2), harness exit **69**, cause **5**. Smallest non-RTL fix: 64K linker script + smaller stack reserve → quicksort runs (`31237` cycles).

### Q3 — counting loops (`LOOPS=800,1800`)

| LOOPS | harness cycles/instret | perf cycles | perf instret | perf cycles/loop |
|------:|------------------------:|------------:|-------------:|-----------------:|
| 800 | 423535 / 423535 | 391283 | 391282 | 489 |
| 1800 | 913023 / 913023 | 880283 | 880282 | 489 |

From the two `perf: cycles` alone:

- cycles/loop = (880283−391283)/(1800−800) = **489**
- outside = 391283 − 800×489 = **83**

Matches `perf: cycles/loop 489`.

Why `perf: cycles` and `perf: instret` differ by 1: retire-log on LOOPS=800 shows SimCtrl `CYCLE_LO` (`0x10001008`) then `INSTRET_LO` (`0x10001010`) at both ends of the window; 39 retire records between the start pair, 38 between the end pair → deltas 391283 vs 391282.

---

## 5. AI-use disclosure

- **Mode:** AI-assisted (**Cursor** and **Claude**) for tooling, log packaging, and English wording. Blanks / find-the-bug / predictions / `make review` answers were student-owned.
- **Wording process (check with course staff if needed under handout § AI rules):** some explanation paragraphs were first written in Chinese by the student, then Claude translated/polished to English; numbers were checked against the student’s own runs. GTKWave screenshots were taken by the student; AI only helped open/zoom the dump, not invent signal values.
- **Use log:**

| Task | Affected part | What AI produced / how handled | Decisions kept by student |
|------|---------------|--------------------------------|---------------------------|
| T1 | public-log capture, note packaging | Cursor ran tests and pasted measured CSV/log tables; Claude translated/polished some English prose from student Chinese drafts | RTL blanks, 1.3/1.7 fixes, Q predictions |
| T1 | §3 evidence | Cursor helped lay out retire-log / decode-spec citations | Which exercises to highlight |

---

## Appendix — commit timeline for predictions

```text
0531206 2026-12-03 Predict T1 Q1 before UART_DIVIDER=43 measurement
1974cb2 2026-12-03 Record Q1 UART=43 and predict divider 16
6db171e 2026-12-03 Complete T1 Q1 measurement and answers
a114889 2026-12-03 Predict T1 Q2 before RAM_BYTES=65536 run
5160a3d 2026-12-03 Record T1 Q2 RAM_BYTES=65536 measurement
e47a5f5 2026-12-03 Record T1 Q3 loop timing measurements
```


## Quiz routines (T1 measurement)

Graded on this single-cycle core (`make -C 1-single-cycle quiz` / `scripts/quiz-grade.py --task 1`). Origin tip with all four programs: [`27c13e7`](https://github.com/dges5202/ca2026-mycpu/commit/27c13e7) (sine+nn; enc/arith earlier in `3e2c320`).

Re-grade **2026-12-16** (`build/t1-logs-quiz-refresh/quiz-grade-t1.log`): **95.1 / 100**, every routine correct.

| Program | Highlights on T1 |
|---------|------------------|
| quiz-enc | mk_b / mk_j **best**; mk_i / mk_s / mk_u correctness-only (`*`, compiled already at reference) |
| quiz-arith | mulu / qmul15 / udivmod / isqrt / clz5 **best**; smin `*` |
| quiz-sine | f32_to_bf16 / mulq15 **best**; fold `*`; sinq **base** |
| quiz-nn | rank / slot / dfs **best**; state_copy / mul16 / net **base** |

Public `test-programs` / `check-rv32emu` / cosim for the four quiz ELFs also **PASS** after the same tip (logs under `build/t1-logs-quiz-refresh/`).
