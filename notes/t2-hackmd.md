# Task 2 (RV32IM) — development note

- Student ID: `Q36141105`
- Profile: `div_latency=66`
- Fork: https://github.com/dges5202/ca2026-mycpu
- Worksheets: `notes/t2-q1.md`, `t2-q2.md`, `t2-q3.md`
- HackMD: https://hackmd.io/@dges5202/arch2026-lab3-t2

---

## 1. Process

1. Exercises **2.1–2.5**: decode/mul/divider datapath + specials + handshake FSM.
2. Exercise **2.6**: `done` was wired to `req.ready` (high in Idle → division “done” in cycle 0). Fixed to `!io.m.div || divider.io.resp.valid`.
3. Chisel literals: `"h80000000".U` / `"hFFFFFFFF".U`.
4. Public checks and report measurements below.

---

## 2. Test logs

### `make test` (from `2-rv32im/`)

```text
Total number of tests run: 70
Suites: completed 14, aborted 0
Tests: succeeded 70, failed 0, canceled 0, ignored 0, pending 0
All tests passed.
```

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

PASS: add, lw, beq, fibonacci, quicksort, sb, strings, muldiv, jit, qrcode, dhrystone, duremark.

FAIL (expected until quiz `routines.S` filled — not a T2 core regression): quiz-arith, quiz-sine, quiz-nn, quiz-enc.

### `make check-rv32emu`

Same C programs PASS vs rv32emu; quiz-* still fail self-checks (unfinished quiz).

### `make cosim-programs`

All listed programs PASS vs golden model (including quiz-* retire agreement / exits).

### `make check-uart`

```text
PASS uart (console on the UART)
PASS uart (console on PUTC)
check-model (uart): PASS
```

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

Against pinned bootcamp `1fdc4d1b0071` (7 exercise files). Same file goes on the course form; copy below for the note.

<details>
<summary>build/bootcamp.patch</summary>

```diff
diff --git a/riscv/src/main/scala/riscv/Alu.scala b/riscv/src/main/scala/riscv/Alu.scala
index a0768e5..cf522f0 100644
--- a/riscv/src/main/scala/riscv/Alu.scala
+++ b/riscv/src/main/scala/riscv/Alu.scala
@@ -13,6 +13,19 @@ class Alu(width: Int = 32) extends Module {
     val b   = Input(UInt(width.W))
     val out = Output(UInt(width.W))
   })
-
-  io.out := ??? // Exercise: compute `a op b` for every AluOp
+  val shamt = io.b(log2Ceil(width) - 1, 0)
+  io.out := MuxLookup(io.op, 0.U(width.W))(
+      Seq(
+          AluOp.Add  -> (io.a + io.b),
+          AluOp.Sub  -> (io.a - io.b),
+          AluOp.Sll  -> (io.a << shamt),
+          AluOp.Slt  -> Mux(io.a.asSInt < io.b.asSInt, 1.U(width.W), 0.U(width.W)),
+          AluOp.Sltu -> Mux(io.a < io.b, 1.U(width.W), 0.U(width.W)),
+          AluOp.Xor  -> (io.a ^ io.b),
+          AluOp.Srl  -> (io.a >> shamt),
+          AluOp.Sra  -> (io.a.asSInt >> shamt).asUInt,
+          AluOp.Or   -> (io.a | io.b),
+          AluOp.And  -> (io.a & io.b)
+      )
+  ) // Exercise: compute `a op b` for every AluOp
 }
diff --git a/riscv/src/main/scala/riscv/BranchUnit.scala b/riscv/src/main/scala/riscv/BranchUnit.scala
index 63f9972..40a6966 100644
--- a/riscv/src/main/scala/riscv/BranchUnit.scala
+++ b/riscv/src/main/scala/riscv/BranchUnit.scala
@@ -15,5 +15,14 @@ class BranchUnit extends Module {
     val taken  = Output(Bool())
   })

-  io.taken := ??? // Exercise: compare a and b as funct3 says
+  io.taken := MuxLookup(io.funct3, false.B)(
+      Seq(
+          0.U -> (io.a === io.b),
+          1.U -> (io.a =/= io.b),
+          4.U -> (io.a.asSInt < io.b.asSInt),
+          5.U -> (io.a.asSInt >= io.b.asSInt),
+          6.U -> (io.a < io.b),
+          7.U -> (io.a >= io.b)
+      )
+  ) // Exercise: compare a and b as funct3 says
 }
diff --git a/riscv/src/main/scala/riscv/DecodeRows.scala b/riscv/src/main/scala/riscv/DecodeRows.scala
index ba5d732..e602bcc 100644
--- a/riscv/src/main/scala/riscv/DecodeRows.scala
+++ b/riscv/src/main/scala/riscv/DecodeRows.scala
@@ -28,7 +28,7 @@ object DecodeRows {
     "BLT"   -> branch,
     "BGE"   -> branch,
     "BLTU"  -> branch,
-    "BGEU"  -> ??? /* Exercise */,
+    "BGEU"  -> branch, /* Exercise */
     "LB"    -> load,
     "LH"    -> load,
     "LW"    -> load,
@@ -39,7 +39,7 @@ object DecodeRows {
     "SW"    -> store,
     "ADDI"  -> imm(Add),
     "SLTI"  -> imm(Slt),
-    "SLTIU" -> ??? /* Exercise */,
+    "SLTIU" -> imm(Sltu), /* Exercise */
     "XORI"  -> imm(Xor),
     "ORI"   -> imm(Or),
     "ANDI"  -> imm(And),
@@ -54,7 +54,7 @@ object DecodeRows {
     "SLTU"   -> reg(Sltu),
     "XOR"    -> reg(Xor),
     "SRL"    -> reg(Srl),
-    "SRA"    -> ??? /* Exercise */,
+    "SRA"    -> reg(Sra), /* Exercise */
     "OR"     -> reg(Or),
     "AND"    -> reg(And),
     "FENCE"  -> Row(Kind.Fence), // a no-op here: nothing else matters
diff --git a/riscv/src/main/scala/riscv/Forward.scala b/riscv/src/main/scala/riscv/Forward.scala
index 70f5c12..1496423 100644
--- a/riscv/src/main/scala/riscv/Forward.scala
+++ b/riscv/src/main/scala/riscv/Forward.scala
@@ -21,6 +21,14 @@ class Forward extends Module {
     val memWb    = Input(Valid(new Result)) // the instruction two ahead
     val value    = Output(UInt(32.W))
   })
-
-  io.value := ??? // Exercise
+    val hitExMem = io.exMem.valid && io.exMem.bits.rd =/= 0.U && io.exMem.bits.rd === io.rs
+    val hitMemWb = io.memWb.valid && io.memWb.bits.rd =/= 0.U && io.memWb.bits.rd === io.rs
+    when(hitExMem){
+        io.value := io.exMem.bits.value
+    }.elsewhen(hitMemWb){
+        io.value := io.memWb.bits.value
+    }.otherwise{
+        io.value := io.regValue
+    }
+  // Exercise
 }
diff --git a/riscv/src/main/scala/riscv/LoadExtend.scala b/riscv/src/main/scala/riscv/LoadExtend.scala
index b4cc65f..0b6c431 100644
--- a/riscv/src/main/scala/riscv/LoadExtend.scala
+++ b/riscv/src/main/scala/riscv/LoadExtend.scala
@@ -16,6 +16,17 @@ class LoadExtend extends Module {
     val rdata  = Input(UInt(32.W))
     val value  = Output(UInt(32.W))
   })
-
-  io.value := ??? // Exercise: shift the bytes down, then extend them as funct3 says
+    val shifted = io.rdata >> (io.offset ## 0.U(3.W))
+    val byte = shifted(7, 0)
+    val half = shifted(15, 0)
+
+  io.value := MuxLookup(io.funct3, 0.U(32.W))(
+      Seq(
+          0.U -> Cat(Fill(24, byte(7)), byte),
+          1.U -> Cat(Fill(16, half(15)), half),
+          2.U -> io.rdata,
+          4.U -> Cat(0.U(24.W), byte),
+          5.U -> Cat(0.U(16.W), half)
+      )
+  ) // Exercise: shift the bytes down, then extend them as funct3 says
 }
diff --git a/riscv/src/main/scala/riscv/PipelineFlush.scala b/riscv/src/main/scala/riscv/PipelineFlush.scala
index 52549ec..ceda8ae 100644
--- a/riscv/src/main/scala/riscv/PipelineFlush.scala
+++ b/riscv/src/main/scala/riscv/PipelineFlush.scala
@@ -19,7 +19,7 @@ class PipelineFlush extends Module {
     val flushExMem = Output(Bool()) // the instruction in EX does not enter MEM
   })

-  io.flushIfId  := ??? // Exercise
-  io.flushIdEx  := ??? // Exercise
-  io.flushExMem := ??? // Exercise
+  io.flushIfId  := io.redirect || io.halt// Exercise
+  io.flushIdEx  := io.redirect || io.halt// Exercise
+  io.flushExMem := io.halt // Exercise
 }
diff --git a/riscv/src/main/scala/riscv/UartTx.scala b/riscv/src/main/scala/riscv/UartTx.scala
index ebf18c8..f40c47a 100644
--- a/riscv/src/main/scala/riscv/UartTx.scala
+++ b/riscv/src/main/scala/riscv/UartTx.scala
@@ -22,12 +22,12 @@ class UartTx(divider: Int) extends Module {
   io.txd  := Mux(io.busy, frame(0), true.B)

   when(!io.busy && io.send.valid) {
-    frame := ??? // Exercise: the stop bit, the data, and the start bit (sent first)
+    frame := 1.U(1.W) ## io.send.bits ## 0.U(1.W) // Exercise: the stop bit, the data, and the start bit (sent first)
     left  := 10.U
     count := (divider - 1).U
   }.elsewhen(io.busy) {
     when(count === 0.U) {
-      frame := ??? // Exercise: the next bit to bit 0
+      frame := frame >> 1 // Exercise: the next bit to bit 0
       left  := left - 1.U
       count := (divider - 1).U
     }.otherwise(count := count - 1.U)
```

</details>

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
| Fire (~25483) | accept once | 1 | 1→0 | 0→1 | 0 | →Setup |
| Setup | load `x/y`, clear `R` | 0 | 0 | 1 | 0 | Setup |
| Iterate | 32 restoring steps | 0 | 0 | 1 | 0 | Iterate |
| Finish / resp (~25551) | one-cycle answer | 0 | 0 | 1→0 | **1** | Finish→Idle |

Moore outputs follow **current** `state`: `ready` only in Idle∧¬kill; `resp.valid` on special Setup or Finish. Kill forces Idle and drops accept/answer.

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

GTKWave for this same division (also used in Q3):

![image](https://hackmd.io/_uploads/HJrBfixxme.png)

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

- **Mode:** AI-assisted (Cursor) for measurement packaging and note sync; student owns mul/div blanks, 2.6 fix, and Q write-ups.
- **Use log:**

| Task | Affected part | What AI produced / how handled | Decisions kept by student |
|------|---------------|--------------------------------|---------------------------|
| T2 | RTL / 2.6 | Debug discussion around `done` vs `resp.valid` | Fix line and explanation |
| T2 | Q1–Q3 + wave | Helped format tables / HackMD upload | Predictions, hand-check iters, screenshot |

---

## 6. Status

- [x] Tests / all 4 mutants / uart logs
- [x] `t2.csv` + `bootcamp.patch` in this note
- [x] 2.5 / 2.6 cycle walk + Q3 wave + hand table
- [ ] Course Google form (fork, five notes, M5 video, patch file, defense) — whole assignment
- Quiz `routines.S` is separate from T2 core credit
