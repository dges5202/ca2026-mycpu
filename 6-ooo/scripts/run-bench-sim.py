#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
"""Run benchmark ELFs on the C++ CoreSystem harness (D-102) and print one CSV row per program.

Usage: scripts/run-bench-sim.py [-j N] [--sim build/bench-sim/bench-sim] [--out DIR] [--arg=+verilator+...] ELF [ELF ...]

Rows: program, timed instret and cycles (the program's own `perf:` lines), IPC, then whole-run counters. A row is
`FAIL` when the program exits nonzero, runs out of cycles, prints no perf lines, or does not print its own check line
(Dhrystone `check: PASS`, CoreMark `Correct operation validated`, Embench `Embench verify: OK`). The console of every
run goes to DIR/<program>.log (default build/bench-sim/logs). Exit status 1 if any row failed;
the harness exits 3, which fails the row, if the cycle accounting does not add up exactly (spec "Cycle accounting").
"""
import argparse
import concurrent.futures as cf
import os
import re
import subprocess
import sys

CHECKS = [("dhrystone", "check: PASS"), ("coremark", "Correct operation validated"), ("embench-", "Embench verify: OK")]
COLS = ["program", "status", "instret", "cycles", "ipc", "br_miss_exec", "br_miss_decode", "ic_miss", "dc_load_miss", "violations"]

EVENTS = {"events": {}, "region": {}}


def run(sim, elf, out, extra):
    name = os.path.splitext(os.path.basename(elf))[0]
    p = subprocess.run([sim, elf, *extra], stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    text = p.stdout.decode("latin-1")
    with open(os.path.join(out, name + ".log"), "w", encoding="utf-8") as f:
        f.write(text)
    num = lambda pat: (lambda m: int(m.group(1)) if m else None)(re.search(pat, text, re.I))
    cyc, ins = num(r"perf: cycles\s*:?\s+(\d+)"), num(r"perf: instret\s*:?\s+(\d+)")
    want = next((c for k, c in CHECKS if name.startswith(k)), None)
    ok = p.returncode == 0 and cyc and ins and (want is None or want in text)
    for what in EVENTS:  # events or region: one dict per program
        m = re.search(rf"(?m)^{what}: (.*)$", text)
        EVENTS[what][name] = dict(zip(m[1].split()[::2], m[1].split()[1::2])) if m else {}
    c = {k: num(rf"^sim:.* {k} (\d+)".replace("^", "(?m)^")) for k in COLS[5:]}
    return [name, "ok" if ok else f"FAIL(exit {p.returncode})", ins, cyc, f"{ins / cyc:.4f}" if cyc and ins else None,
            *(c[k] for k in COLS[5:])]


def main():
    a = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    a.add_argument("-j", type=int, default=4)
    a.add_argument("--sim", default=os.path.join(root, "build/bench-sim/bench-sim"))
    a.add_argument("--out", default=os.path.join(root, "build/bench-sim/logs"))
    a.add_argument("--arg", action="append", default=[], help="extra argument for the simulator")
    a.add_argument("--events", help="write the event counts of the timed region to this CSV")
    a.add_argument("elf", nargs="+")
    o = a.parse_args()
    os.makedirs(o.out, exist_ok=True)
    print(",".join(COLS), flush=True)
    bad = False
    with cf.ThreadPoolExecutor(o.j) as ex:
        for r in ex.map(lambda e: run(o.sim, e, o.out, o.arg), o.elf):
            bad |= r[1] != "ok"
            print(",".join("" if x is None else str(x) for x in r), flush=True)
    if o.events:
        rows = {p: e for p, e in sorted(EVENTS["region"].items()) if e}
        with open(o.events, "w", encoding="utf-8") as f:
            f.write("program," + ",".join(next(iter(rows.values()), {})) + "\n")
            f.writelines(p + "," + ",".join(e.values()) + "\n" for p, e in rows.items())
        bad |= len(rows) != len(o.elf)
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
