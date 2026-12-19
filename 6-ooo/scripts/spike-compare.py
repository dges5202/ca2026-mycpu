#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
"""Compare every commit of whole programs on MyCPU with Spike: pc, instruction, rd value, store address and data.

Usage: source scripts/ooo-env.sh && scripts/spike-compare.py [--sim build/bench-sim/bench-sim] [--corrupt N] PROGRAM.elf ...

From the entry to `bench_mark_stop` (after it the program prints its cycle counts, which differ). Cycle and instret values differ
by design: a register or memory word that holds one is followed until it is overwritten, and the number of results accepted for
that reason is printed. --corrupt N changes one bit of the first register result from commit N on, to check that this script
notices. Programs run in parallel. Exit status 1 if any program differs.
"""
import argparse
import os
import re
import shutil
import subprocess
import sys
import tempfile
from concurrent.futures import ProcessPoolExecutor

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SPIKE = os.environ.get("SPIKE", os.path.expanduser("~/.local/opt/spike/bin/spike"))
COUNTERS = {0xC00, 0xC01, 0xC02, 0xC80, 0xC81, 0xC82, 0xB00, 0xB02, 0xB80, 0xB82} | set(range(0xB03, 0xB20)) | set(range(0xB83, 0xBA0))
LINE = re.compile(r"core\s+0: 3 0x([0-9a-f]+) \(0x([0-9a-f]+)\)(?: x(\d+)\s+0x([0-9a-f]+))?(?:.*? mem 0x([0-9a-f]+)(?: 0x([0-9a-f]+))?)?")
RAM = 0x80000000


def core_commits(path):
    """pc, inst, rd, rd value, store (address, bytes, data) or None"""
    for l in open(path):
        if l[0] == "C":
            f = l.split()
            store = None
            if f[6] == "1" and f[7] == "1":
                n = int(f[9])
                store = (int(f[8], 16), n, int(f[10], 16) & ((1 << 8 * n) - 1))
            yield int(f[2], 16), int(f[3], 16), int(f[4]), int(f[5], 16), store


def spike_commits(path):
    """The same, and the word address of a load"""
    on = False
    for l in open(path):
        m = LINE.match(l)
        if m:
            pc = int(m[1], 16)
            on = on or pc >= RAM  # skip Spike's boot ROM
            if on:
                store = (int(m[5], 16), len(m[6]) // 2, int(m[6], 16)) if m[6] else None
                yield pc, int(m[2], 16), int(m[3] or 0), int(m[4] or "0", 16), store, int(m[5] or "0", 16) & ~3


def compare(sim, elf, corrupt):
    nm = subprocess.check_output(["riscv64-unknown-elf-nm", elf], text=True).splitlines()
    stop = next(int(l.split()[0], 16) for l in nm if l.endswith(" bench_mark_stop"))
    d = tempfile.mkdtemp()
    ev, log = os.path.join(d, "core"), os.path.join(d, "spike")
    os.mkfifo(ev)
    os.mkfifo(log)
    quiet = dict(stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    procs = [subprocess.Popen([sim, elf, "+events=" + ev, "+commits=0:999999999", "+full"], **quiet),
             subprocess.Popen([SPIKE, "--isa=rv32im_zicsr_zicntr_zihpm_zifencei", f"-m{RAM:#x}:0x400000,0x10001000:0x1000",
                               "--log-commits", "--log=" + log, elf], **quiet)]
    n = stores = accepted = 0
    regs, words = set(), set()  # registers and memory words that hold a counter value
    bad, done = None, False
    for a, b in zip(core_commits(ev), spike_commits(log)):
        if corrupt is not None and n >= corrupt and a[2]:
            corrupt = None
            a = a[:3] + (a[3] ^ 1,) + a[4:]
        pc, inst, rd, val, st = a
        if pc == stop and b[0] == stop:
            done = True
            break
        op, rs1, rs2 = inst & 0x7F, inst >> 15 & 31, inst >> 20 & 31
        if a[:3] != b[:3] or (st is None) != (b[4] is None) or (
                st and (st[:2] != b[4][:2] or (st[2] != b[4][2] and rs2 not in regs))):
            bad = (a, b)
            break
        if st:
            stores += 1
            (words.add if rs2 in regs else words.discard)(st[0] & ~3)
        if rd and val != b[3]:
            from_counter = ((op == 0x73 and inst >> 20 in COUNTERS) or (op == 0x03 and b[5] in words)
                            or (rs1 in regs and op in (0x13, 0x33)) or (rs2 in regs and op == 0x33))
            if not from_counter:
                bad = (a, b)
                break
            regs.add(rd)
            accepted += 1
        elif rd:
            regs.discard(rd)
        n += 1
    for p in procs:
        p.kill()
        p.wait()
    shutil.rmtree(d)
    res = "DIFFERENT at commit %d: core %s spike %s" % (n, *bad) if bad else "same" if done else "ENDED EARLY"
    return f"{os.path.basename(elf)}: {res}; {n} commits, {stores} stores, {accepted} counter values accepted", res == "same"


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--sim", default=os.path.join(ROOT, "build/bench-sim/bench-sim"))
    p.add_argument("--corrupt", type=int)
    p.add_argument("elf", nargs="+")
    o = p.parse_args()
    ok = True
    with ProcessPoolExecutor(5) as ex:
        for text, good in ex.map(compare, [o.sim] * len(o.elf), o.elf, [o.corrupt] * len(o.elf)):
            print(text, flush=True)
            ok &= good
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
