#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
"""Check that MyCPU and RSD commit the same instructions in the timed region (M6 exit criterion).

Usage: scripts/pc-stream-compare.py --rsd-root DIR MYCPU.elf RSD.elf [MYCPU.elf RSD.elf ...]

Runs both programs and compares the commit PCs one by one. A PC is compared as function + offset, because the two
linker scripts may place functions differently, and the instructions themselves are compared too, without
the immediates that hold addresses. The timed region runs from the first reads of the counters to the next one at least 1000 instructions later; the
functions that read the counters (start / stop) are left out, as RSD reads 32-bit counters and MyCPU 64-bit ones (D-043).

DIR is an RSD tree built with comparison/rsd-patches/experiments/EVENTTRACE-dump.patch on top of the freeze patches. MyCPU runs on
build/bench-sim/bench-sim (D-102). Exit status 1 if any pair differs.
"""
import argparse
import array
import bisect
import os
import re
import subprocess
import sys
import tempfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
GCC = "riscv64-unknown-elf-"
COUNTERS = {0xC00, 0xC02, 0xC80, 0xC82, 0xB00, 0xB02, 0xB80, 0xB82}


class Image:
    """Instructions of an ELF by pc modulo 64 KiB: (function, offset), encoding."""

    def __init__(self, elf):
        syms = []
        for l in subprocess.check_output([GCC + "nm", "-n", elf], text=True).splitlines():
            p = l.split()
            if len(p) == 3 and p[1] in "tTwW":
                syms.append((int(p[0], 16), p[2]))
        starts = [a for a, _ in syms]
        self.key, self.enc, self.func = {}, {}, {}
        for l in subprocess.check_output([GCC + "objdump", "-d", elf], text=True).splitlines():
            m = re.match(r"\s*([0-9a-f]+):\s+([0-9a-f]{8})\s", l)
            if m:
                pc = int(m[1], 16)
                a, n = syms[bisect.bisect_right(starts, pc) - 1]
                self.key[pc & 0xFFFF], self.enc[pc & 0xFFFF], self.func[pc & 0xFFFF] = (n, pc - a), int(m[2], 16), n
        self.reads = {p for p, e in self.enc.items() if e & 0x7F == 0x73 and (e >> 12) & 3 == 2 and e >> 20 in COUNTERS}


def shape(e):
    """The encoding without immediates that can hold an address."""
    op = e & 0x7F
    if op in (0x37, 0x17, 0x6F):  # lui auipc jal
        return e & 0xFFF
    if op in (0x13, 0x03, 0x67) and not (op == 0x13 and (e >> 12) & 3 == 1):  # addi.. loads jalr
        return e & 0xFFFFF
    if op == 0x23:  # stores
        return e & 0x1FFF07F
    return e


def region(lines, img):
    """PCs of the timed region, from the `C cycle pc` lines of one run."""
    out, state, fn = array.array("H"), 0, None
    for l in lines:
        if not l.startswith("C "):
            continue
        pc = int(l[-5:], 16)
        if state == 0:
            if pc in img.reads:
                state, fn = 1, img.func[pc]
        elif state == 1:  # rest of the start function
            if img.func.get(pc) != fn:
                state = 2
                out.append(pc)
        elif pc in img.reads:
            stop = img.func[pc]
            while out and img.func[out[-1]] == stop:
                out.pop()
            if len(out) >= 1000:
                return out
            out, state, fn = array.array("H"), 1, stop  # still the start: cycle and instret read by two functions
        else:
            out.append(pc)
    return None


def run_mycpu(sim, elf, img):
    with tempfile.TemporaryDirectory() as d:
        fifo = os.path.join(d, "ev")
        os.mkfifo(fifo)
        p = subprocess.Popen([sim, elf, "+events=" + fifo, "+commits=0:999999999"], stdout=subprocess.DEVNULL)
        with open(fifo) as f:
            r = region(f, img)
        p.kill()
        p.wait()
    return r


def run_rsd(rsd, elf, img):
    src = os.path.join(rsd, "Processor/Src")
    with tempfile.TemporaryDirectory(dir=os.path.join(src, "Verification/TestCode")) as d:
        rom = os.path.join(d, "code.rom.bin")
        keep = [x for s in ("text", "rodata", "srodata", "eh_frame", "bss", "data", "sbss", "sdata")
                for x in ("--only-section", f".{s}*")]
        subprocess.check_call([GCC + "objcopy", "-O", "binary", "--strip-all", *keep, "--set-start=4096", "--pad-to=65536", elf, rom])
        with open(os.path.join(d, "code.bin"), "wb") as o, open(rom, "rb") as i:
            o.write(bytes(4096) + i.read())
        subprocess.check_call([sys.executable, os.path.join(rsd, "Processor/Tools/TestDriver/BinaryToHex.py"),
                               os.path.join(d, "code.bin"), os.path.join(d, "code.hex"), "65536"], stdout=subprocess.DEVNULL)
        p = subprocess.Popen(["../Project/Verilator/obj_dir/VTestMain", "+TEST_CODE=" + os.path.relpath(d, src),
                              "+MAX_TEST_INSTRUCTIONS=40000000", "+MAX_NO_COMMIT_CYCLES=5000", "+MAX_TEST_CYCLES=0",
                              "+ENABLE_PC_GOAL=1", "+CFROM=0", "+CTO=999999999"], cwd=src, stdout=subprocess.PIPE,
                             stderr=subprocess.STDOUT, text=True, errors="replace")
        r = region(p.stdout, img)
        p.kill()
        p.wait()
    return r


def compare(sim, rsd, me, re_):
    name = os.path.splitext(os.path.basename(me))[0]
    im, ir = Image(me), Image(re_)
    a, b = run_mycpu(sim, me, im), run_rsd(rsd, re_, ir)
    if not a or not b:
        return f"{name},NO REGION,{a and len(a)},{b and len(b)},", False
    for i, (x, y) in enumerate(zip(a, b)):
        if im.key[x] != ir.key[y]:
            return f"{name},DIFFERENT,{len(a)},{len(b)},at {i}: MyCPU {im.key[x]} RSD {ir.key[y]}", False
    if len(a) != len(b):
        return f"{name},DIFFERENT LENGTH,{len(a)},{len(b)},", False
    bad = {im.key[x] for x, y in set(zip(a, b)) if shape(im.enc[x]) != shape(ir.enc[y])}
    if bad:
        return f"{name},DIFFERENT INSTRUCTIONS,{len(a)},{len(b)},{sorted(bad)[:3]}", False
    return f"{name},same,{len(a)},{len(b)},{im.func[a[0]]}..{im.func[a[-1]]}; {len(set(a))} static", True


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--rsd-root", required=True)
    p.add_argument("--sim", default=os.path.join(ROOT, "build/bench-sim/bench-sim"))
    p.add_argument("elf", nargs="+")
    o = p.parse_args()
    print("program,result,mycpu_commits,rsd_commits,note", flush=True)
    ok = True
    for me, r in zip(o.elf[::2], o.elf[1::2]):
        text, good = compare(o.sim, os.path.abspath(o.rsd_root), me, r)
        print(text, flush=True)
        ok &= good
    return 0 if ok and len(o.elf) % 2 == 0 else 1


if __name__ == "__main__":
    sys.exit(main())
