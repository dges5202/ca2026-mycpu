#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
"""Run the self-checking ACT4 tests that Lab 3 built for its T3 core on a bench-sim harness.

  scripts/act4-run.py <bench-sim> [directory of ELFs, default $LAB3/build/act4/mycpu-t3/elfs] [-j N]

A test passes if it exits 0 and prints RVCP-SUMMARY ... TEST PASSED. Exit status 1 if one does not.
"""
import argparse
import concurrent.futures as cf
import os
import pathlib
import subprocess
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
a = argparse.ArgumentParser()
a.add_argument("sim")
a.add_argument("elfs", nargs="?", default=pathlib.Path(os.environ.get("LAB3", ROOT.parent / "ca2026-mycpu")) / "build/act4/mycpu-t3/elfs")
a.add_argument("-j", type=int, default=6)
a = a.parse_args()
elfs = sorted(pathlib.Path(a.elfs).rglob("*.elf"))


def run(elf):
    p = subprocess.run([a.sim, elf, "20000000"], stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    out = p.stdout.decode("latin-1")
    return p.returncode == 0 and "TEST PASSED" in out, p.returncode, out


passed = 0
with cf.ThreadPoolExecutor(a.j) as ex:
    for elf, (ok, code, out) in zip(elfs, ex.map(run, elfs)):
        passed += ok
        print("PASS" if ok else f"FAIL (exit {code})", elf.relative_to(a.elfs), flush=True)
        if not ok:
            print("    " + "\n    ".join(out.strip().splitlines()[-8:]))
print(f"{passed} of {len(elfs)} passed")
sys.exit(passed != len(elfs) or not elfs)
