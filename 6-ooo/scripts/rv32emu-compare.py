#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
"""Console output and exit code of Lab 3's programs on this core against rv32emu.

  scripts/rv32emu-compare.py <bench-sim> [-j N]      LAB3: the Lab 3 repository, with rv32emu and the programs built (default: the parent of 6-ooo)

The programs are those of class `user` in Lab 3's software/programs/MANIFEST, `jit` among them, built by Lab 3 for either
platform (build/sw/{mycpu,rv32emu}/rv32im_zicsr). Not compared: lines that begin with `perf:` (cycle counts), and q3-minstret,
whose exit code is a sum of absolute `minstret` values, and rv32emu's `minstret` reads 0. Exit status 1 on a difference.
"""
import argparse
import concurrent.futures as cf
import os
import pathlib
import re
import subprocess
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
LAB3 = pathlib.Path(os.environ.get("LAB3", ROOT.parent)).resolve()
a = argparse.ArgumentParser()
a.add_argument("sim")
a.add_argument("-j", type=int, default=4)
a = a.parse_args()
names = re.findall(r"^(\S+)\s+user\s", (LAB3 / "software/programs/MANIFEST").read_text(), re.M)
names.remove("q3-minstret")


def out(cmd):
    p = subprocess.run(list(map(str, cmd)), stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
    text = re.split(r"\nsim: exit ", p.stdout.decode("latin-1"))[0]
    return p.returncode, [l for l in text.splitlines() if not l.startswith("perf:")]


def run(n):
    elf = f"build/sw/{{}}/rv32im_zicsr/{n}.elf"
    return (out([LAB3 / "externals/rv32emu/build/rv32emu", "-q", LAB3 / elf.format("rv32emu")]),
            out([a.sim, LAB3 / elf.format("mycpu"), 100000000]))


bad = 0
with cf.ThreadPoolExecutor(a.j) as ex:
    for n, (emu, core) in zip(names, ex.map(run, names)):
        bad += emu != core
        print("PASS" if emu == core else "FAIL", n, f"exit {core[0]}, {len(core[1])} lines", flush=True)
        if emu != core:
            print(f"    rv32emu: exit {emu[0]} {emu[1][:12]}\n    core: exit {core[0]} {core[1][:12]}")
print(f"{len(names) - bad} of {len(names)} the same")
sys.exit(bad != 0)
