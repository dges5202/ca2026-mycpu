#!/usr/bin/env python3
"""Dynamic counts of instruction pairs that could be fused (idea I-8), on Embench as RSD runs it.

Runs RSD's Verilator model on each benchmark's code.hex (built by scripts/rsd-run-embench.sh) with its
per-commit register CSV sent through a FIFO, takes the committed PCs between the call of start_trigger
and the call of stop_trigger (the timed region), and looks each instruction up in the ELF.

A pair counts when the second instruction commits right after the first. "line" = both in one aligned
8-byte fetch line (our fetch takes 2 instructions from one line), so decode sees them together.
div/rem: the same operands and signedness, the second within 16 instructions, with no write to the
operands (or of the first result over an operand) in between.
"""
import os, re, subprocess, sys, tempfile, threading
from collections import Counter
from pathlib import Path

ROOT = Path(sys.argv[1]) if len(sys.argv) > 1 else Path.cwd()
TB = ROOT / "third_party/rsd/Processor/Project/Verilator/obj_dir/VTestMain"
EMB = ROOT / "third_party/rsd/Processor/Src/Verification/TestCode/Embench"
GCC = "riscv64-unknown-elf-"
BENCHES = sys.argv[2].split(",") if len(sys.argv) > 2 else sorted(
    d.name for d in EMB.iterdir() if (d / "code.hex").exists() and d.name != "cubic-test")

def code_map(elf):
    m = {}
    for l in subprocess.run([GCC + "objdump", "-d", str(elf)], capture_output=True, text=True).stdout.splitlines():
        p = re.match(r"^\s*([0-9a-f]+):\s+([0-9a-f]{8})\s", l)
        if p:
            m[int(p.group(1), 16)] = int(p.group(2), 16)
    return m

def sym(elf, name):
    for l in subprocess.run([GCC + "nm", str(elf)], capture_output=True, text=True).stdout.splitlines():
        f = l.split()
        if len(f) == 3 and f[2] == name:
            return int(f[0], 16)
    raise SystemExit(f"{name} not in {elf}")

def dec(w):
    op = w & 0x7f; rd = (w >> 7) & 31; f3 = (w >> 12) & 7; rs1 = (w >> 15) & 31; rs2 = (w >> 20) & 31
    f7 = w >> 25; imm = (w >> 20) - (1 << 12 if w >> 31 else 0)
    k = "other"
    if op == 0x37: k = "lui"
    elif op == 0x17: k = "auipc"
    elif op == 0x67: k = "jalr"
    elif op == 0x6f: k = "jal"
    elif op == 0x03: k = "load"
    elif op == 0x23: k = "store"
    elif op == 0x63: k = "branch"
    elif op == 0x13:
        k = {0: "addi", 1: "slli", 2: "slti", 3: "sltiu", 5: "srxi"}.get(f3, "aluimm")
        if f3 == 5: k = "srai" if f7 & 0x20 else "srli"
    elif op == 0x33:
        if f7 == 1: k = {4: "div", 5: "divu", 6: "rem", 7: "remu"}.get(f3, "mul")
        else: k = {0: "sub" if f7 & 0x20 else "add", 2: "slt", 3: "sltu"}.get(f3, "alu")
    writes = op in (0x37, 0x17, 0x67, 0x6f, 0x03, 0x13, 0x33)
    srcs = (rs1,) if op in (0x67, 0x03, 0x13) else (rs1, rs2) if op in (0x23, 0x63, 0x33) else ()
    return k, (rd if writes else 0), rs1, rs2, imm, srcs

PAIRS = ["lui+addi", "auipc+addi", "auipc+jalr", "lui+load/store", "slli+add", "slli+srli", "add+load",
         "slt+branch", "div+rem adjacent", "div+rem within 16"]

def pair(a, b):
    ka, rda, _, _, ia, _ = a; kb, rdb, s1b, s2b, ib, _ = b
    if rda == 0: return None
    if ka == "lui" and kb == "addi" and rdb == rda and s1b == rda: return "lui+addi"
    if ka == "auipc" and kb == "addi" and rdb == rda and s1b == rda: return "auipc+addi"
    if ka == "auipc" and kb == "jalr" and s1b == rda: return "auipc+jalr"
    if ka == "lui" and kb in ("load", "store") and s1b == rda: return "lui+load/store"
    if ka == "slli" and 1 <= (ia & 31) <= 3 and kb == "add" and rdb == rda and rda in (s1b, s2b): return "slli+add"
    if ka == "slli" and kb == "srli" and rdb == rda and s1b == rda: return "slli+srli"
    if ka == "add" and kb == "load" and rdb == rda and s1b == rda: return "add+load"
    if ka in ("slt", "sltu", "slti", "sltiu") and kb == "branch" and rda in (s1b, s2b): return "slt+branch"
    return None

DIVP = {"div": "rem", "rem": "div", "divu": "remu", "remu": "divu"}

def run(b):
    d = EMB / b; elf = d / "code.elf"
    code = code_map(elf); t0 = sym(elf, "start_trigger"); t1 = sym(elf, "stop_trigger")
    tmp = Path(tempfile.mkdtemp()); fifo = tmp / "reg.csv"; os.mkfifo(fifo)
    tb = subprocess.Popen([str(TB), f"+TEST_CODE={d}", f"+REG_CSV_FILE={fifo}", "+SHOW_SERIAL_OUT=0",
                           "+MAX_TEST_CYCLES=200000000", "+MAX_NO_COMMIT_CYCLES=100000"],
                          cwd=tmp, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
    out = []; th = threading.Thread(target=lambda: out.append(tb.stdout.read())); th.start()
    c = Counter(); n = 0; on = False; prev = None; prevpc = -8; recent = []  # recent: (decoded, idx)
    with open(fifo) as f:
        for line in f:
            p = line.split(",", 2)
            if len(p) < 3: continue
            try: pc = int(p[1], 16)
            except ValueError: continue
            if pc == t0: on = True
            elif pc == t1: on = False
            if not on: prev = None; continue
            w = code.get(pc)
            if w is None: prev = None; continue
            x = dec(w); n += 1; c[x[0]] += 0
            if x[0] in DIVP: c["div/rem ops"] += 1
            if prev is not None:
                k = pair(prev, x)
                if k:
                    c[k] += 1
                    if prevpc // 8 == pc // 8 and prevpc + 4 == pc: c[k + " (line)"] += 1
            if x[0] in DIVP:
                for j in range(len(recent) - 1, -1, -1):
                    y, i = recent[j]
                    if y[0] == DIVP[x[0]] and y[2:4] == x[2:4]:
                        c["div+rem within 16"] += 1
                        if j == len(recent) - 1: c["div+rem adjacent"] += 1
                        recent.clear(); break
                    if n - i > 16: break
            # an instruction that writes an operand ends the window for earlier divides
            if x[1]: recent = [(y, i) for (y, i) in recent if x[1] not in y[2:4] or y[0] not in DIVP]
            if x[0] in DIVP and x[1] not in x[2:4]: recent.append((x, n))
            elif x[0] in DIVP: recent.clear()
            recent = recent[-16:]
            prev = x; prevpc = pc
    tb.wait(); th.join(); fifo.unlink(); tmp.rmdir()
    if "pc_goal" not in out[0]: print(f"# {b}: RSD did not reach PC_GOAL", file=sys.stderr)
    return n, c

hdr = "| Bench | Instructions | " + " | ".join(PAIRS) + " | div/rem ops |"
print(hdr); print("|" + "---|" * (len(PAIRS) + 3))
tot = Counter(); totn = 0
for b in BENCHES:
    n, c = run(b); totn += n; tot.update(c); tot["_n"] += 0
    cell = lambda k: f"{1000 * c[k] / n:.1f}" if n else "-"
    print(f"| {b} | {n} | " + " | ".join(cell(k) for k in PAIRS) + f" | {cell('div/rem ops')} |", flush=True)
cell = lambda k: f"{1000 * tot[k] / totn:.1f}"
print(f"| **all** | {totn} | " + " | ".join(cell(k) for k in PAIRS) + f" | {cell('div/rem ops')} |")
print("\nPer 1000 instructions. Same 8-byte line, per 1000: " +
      ", ".join(f"{k} {1000 * tot[k + ' (line)'] / totn:.1f}" for k in PAIRS[:8]))
