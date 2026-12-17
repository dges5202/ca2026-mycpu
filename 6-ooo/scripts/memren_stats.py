#!/usr/bin/env python3
"""Upper bound for memory renaming (store -> load value passing at rename), on RSD's runs.

Runs RSD's Verilator model on each program's code.hex with its per-commit register CSV (one line per
committed instruction: cycle, pc, x0..x31 before the instruction) sent through a FIFO, computes each
load's and store's address from the registers, and for each load finds the youngest older store that
wrote each of its bytes.

Counted per load (in the timed region: start_trigger .. stop_trigger when the ELF has them, else all):
  fwd<=W   one store wrote all the load's bytes, at most W instructions before it (W = 64: RSD's ROB;
           32), so it is likely still in flight: what STL forwarding serves today.
  same     of those, the same address and size (the store's register value is the load's value for
           lw; for lb/lh/lbu/lhu up to the extension): what renaming handles most easily.
  pred     of `same`, the load's last pairing (by pc) named the same store pc: a last-pair predictor
           with no limit on table size would have renamed it right.
  wrong    the load's last pairing named a store pc, but this time no such pairing (fwd<=64 from that
           store pc): renaming would have mispredicted.
"""
import os, re, subprocess, sys, tempfile, threading
from collections import Counter, deque
from pathlib import Path

ROOT = Path(sys.argv[1])
TB = ROOT / "third_party/rsd/Processor/Project/Verilator/obj_dir/VTestMain"
TC = ROOT / "third_party/rsd/Processor/Src/Verification/TestCode"
GCC = "riscv64-unknown-elf-"
EMB = sorted(d.name for d in (TC / "Embench").iterdir() if (d / "code.hex").exists() and d.name != "cubic-test")
PROGS = [("Coremark", TC / "Coremark/Coremark"), ("MycpuDhrystone", TC / "MycpuDhrystone")] + \
        [(b, TC / "Embench" / b) for b in EMB]
if len(sys.argv) > 2 and sys.argv[2] != "all":
    want = sys.argv[2].split(",")
    PROGS = [p for p in PROGS if p[0] in want]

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
    return None

def memop(w):
    """(is_store, size, rs1, imm) of a load or store, else None."""
    op = w & 0x7f; f3 = (w >> 12) & 7; rs1 = (w >> 15) & 31
    if op == 0x03:
        imm = (w >> 20) - (1 << 12 if w >> 31 else 0)
        return False, 1 << (f3 & 3), rs1, imm
    if op == 0x23:
        imm = ((w >> 25) << 5 | (w >> 7) & 31) - (1 << 12 if w >> 31 else 0)
        return True, 1 << (f3 & 3), rs1, imm
    return None

W2 = 32
W = 64

def run(name, d):
    elf = d / "code.elf"
    code = code_map(elf); t0 = sym(elf, "start_trigger"); t1 = sym(elf, "stop_trigger")
    tmp = Path(tempfile.mkdtemp()); fifo = tmp / "reg.csv"; os.mkfifo(fifo)
    tb = subprocess.Popen([str(TB), f"+TEST_CODE={d}", f"+REG_CSV_FILE={fifo}", "+SHOW_SERIAL_OUT=0",
                           "+MAX_TEST_CYCLES=400000000", "+MAX_NO_COMMIT_CYCLES=100000"],
                          cwd=tmp, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
    out = []; th = threading.Thread(target=lambda: out.append(tb.stdout.read())); th.start()
    c = Counter(); n = 0; on = t0 is None
    owner = {}        # byte address -> (store index n, store pc, store addr, size)
    last = {}         # load pc -> store pc of its last pairing (or None)
    dist = Counter()
    with open(fifo) as f:
        for line in f:
            p = line.split(",")
            if len(p) < 34: continue
            try: pc = int(p[1], 16)
            except ValueError: continue
            if t0 is not None:
                if pc == t0: on = True
                elif pc == t1: on = False
            w = code.get(pc)
            if w is None: continue
            m = memop(w)
            if on: n += 1
            if m is None: continue
            st, size, rs1, imm = m
            a = (int(p[2 + rs1], 16) + imm) & 0xffffffff
            if st:
                for b in range(size): owner[a + b] = (n, pc, a, size)
                if on: c["stores"] += 1
                continue
            if not on: continue
            c["loads"] += 1
            o = [owner.get(a + b) for b in range(size)]
            one = o[0] is not None and all(x is not None and x[0] == o[0][0] for x in o)
            pair = None
            if one:
                sn, spc, sa, ssz = o[0]
                dd = n - sn
                if dd <= W:
                    pair = spc
                    c["fwd<=64"] += 1
                    if dd <= W2: c["fwd<=32"] += 1
                    dist[min(dd // 8 * 8, 64)] += 1
                    if sa == a and ssz == size:
                        c["same"] += 1
                        if last.get(pc) == spc: c["pred"] += 1
            if last.get(pc) is not None and last.get(pc) != pair: c["wrong"] += 1
            last[pc] = pair
    tb.wait(); th.join(); fifo.unlink(); tmp.rmdir()
    if "pc_goal" not in out[0].lower() and "PC_GOAL" not in out[0]:
        print(f"# {name}: RSD did not reach PC_GOAL", file=sys.stderr)
    return n, c, dist

COLS = ["loads", "fwd<=32", "fwd<=64", "same", "pred", "wrong"]
print("| Program | Instructions | loads /1000 | fwd<=32 % | fwd<=64 % | same % | pred % | wrong % |")
print("|---|---|---|---|---|---|---|---|")
tot = Counter(); totn = 0; td = Counter()
def row(name, n, c):
    L = c["loads"] or 1
    pct = lambda k: f"{100 * c[k] / L:.1f}"
    return (f"| {name} | {n} | {1000 * c['loads'] / n:.0f} | " +
            " | ".join(pct(k) for k in COLS[1:]) + " |")
for name, d in PROGS:
    n, c, dist = run(name, d)
    if name not in ("Coremark", "MycpuDhrystone"):
        totn += n; tot.update(c); td.update(dist)
    print(row(name, n, c), flush=True)
print(row("**Embench all**", totn, tot))
print("\n% of loads. fwd: one store wrote all its bytes, at most 32 / 64 instructions before. same: same "
      "address and size. pred: same, and its last pairing named that store pc. wrong: the last pairing "
      "named a store pc but this time there was none from it.")
print("Embench distance store -> load (instructions, buckets of 8, of fwd<=64): " +
      ", ".join(f"{k}-{k + 7}: {100 * v / max(1, tot['fwd<=64']):.0f}%" for k, v in sorted(td.items())))
