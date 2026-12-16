#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
"""Same latency probe on RSD and MyCPU (PROGRESS item 00, verif/probe/latency.S).

  latency_probe.py build    compile the probe into build/latency-probe/ (also runs Spike)
  latency_probe.py rsd      run it on RSD's Verilator model
  latency_probe.py report   print both cores side by side

`src/test/scala/ooo/LatencyProbeSpec.scala` does all three and writes MyCPU's commit trace
(`mycpu.csv`: cycle, pc). Caches differ (RSD: real, warmed up by earlier passes; MyCPU: ideal), so
the numbers are for hits only.
"""
from __future__ import annotations

import sys
from statistics import median
from pathlib import Path

import rsd_cosim as rc

OUT = rc.ROOT / "build/latency-probe"
ELF = OUT / "latency.elf"

# name, what it measures, instructions per step of a chain (0: no chain, report the plain distance)
KERNELS = [
    ("alu", "ALU to ALU", 1),
    ("load", "load to load address", 1),
    ("loadalu", "load, ALU, next load", 2),
    ("mul", "mul to mul", 1),
    ("div1", "divide to divide, 1-bit quotient", 1),
    ("div16", "divide to divide, 16-bit quotient", 1),
    ("par", "32 independent ALU ops", 0),
    ("misp", "operand of a mispredicted branch to its target, empty pipeline", 0),
    ("mispfull", "same, window full of wrong path", 0),
    ("jal", "jal without BTB entry to its target", 0),
    ("viol", "operand of a store to the violating load", 0),
    ("csr", "ALU, CSR read, ALU", 0),
    ("icmiss", "straight-line code, I$ miss on every 8-byte line", 2),
    ("dcmiss", "load to load address, D$ miss on every load", 1),
]


def build() -> None:
    OUT.mkdir(parents=True, exist_ok=True)
    rc.sh([f"{rc.GCC}gcc", "-march=rv32im_zicsr", "-mabi=ilp32", "-nostdlib", "-static", "-DRSD_END",
           "-Wl,-e,_env_start", f"-Wl,-Ttext-segment={rc.TEST_TEXT_BASE:#x}",
           f"-Wl,--section-start=.rsd_end={rc.RSD_END_ADDR:#x}", "-o", str(ELF),
           str(rc.ROOT / "verif/spike/env.S"), str(rc.ROOT / "verif/probe/latency.S")])
    img, lo = rc.flat_image(ELF, OUT), rc.image_start(ELF)
    (OUT / "mycpu.bin").write_bytes(img[rc.TEST_TEXT_BASE - lo:])
    syms = rc.sh([f"{rc.GCC}nm", str(ELF)])
    (OUT / "symbols.txt").write_text("".join(f"{l.split()[2]} {l.split()[0]}\n" for l in syms.splitlines()))
    commits = rc.parse_spike_log(rc.run_spike(ELF, OUT))
    first, last = rc.symbol(ELF, "_start"), rc.symbol(ELF, "probe_done")
    pcs = [pc for pc, _, _ in commits]
    pcs = pcs[pcs.index(first):pcs.index(last) + 1]
    (OUT / "spike.txt").write_text("\n".join(f"{p:08x}" for p in pcs) + "\n")


def rsd() -> None:
    rc.build_code_hex("latency", rc.flat_image(ELF, OUT), rc.image_start(ELF), rc.symbol(ELF, "_env_start"), OUT)
    rows = [[f.strip() for f in l.split(",")] for l in rc.run_rsd(OUT).read_text().splitlines()]
    rows = [(int(r[0]), int(r[1], 16)) for r in rows if len(r) >= 34]
    (OUT / "rsd.csv").write_text("".join(f"{c},{pc:08x}\n" for c, pc in rows))


def measure(csv: Path) -> dict:
    """Per kernel, in the last pass: median step of a chain, else the distance of its two labels."""
    commits = [(int(c), int(p, 16)) for c, p in (l.split(",") for l in csv.read_text().splitlines())]
    want = [int(l, 16) for l in (OUT / "spike.txt").read_text().splitlines()]
    pcs = [p for _, p in commits]
    i = pcs.index(want[0])
    if pcs[i:i + len(want)] != want:
        raise SystemExit(f"{csv.name}: commits differ from Spike")
    at = {pc: cyc for cyc, pc in commits[i:i + len(want)]}
    out = {}
    for n, _, k in KERNELS:
        a, b = rc.symbol(ELF, f"m_{n}_a"), rc.symbol(ELF, f"m_{n}_b")
        steps = [at[pc] - at[pc - 4 * k] for pc in range(a + 4 * k, b + 1, 4 * k)] if k else [at[b] - at[a]]
        out[n] = median(steps)
    return out


def report() -> None:
    r, m = measure(OUT / "rsd.csv"), measure(OUT / "mycpu.csv")
    print("| Probe | What | RSD | MyCPU | Same? |\n|---|---|---|---|---|")
    for n, what, _ in KERNELS:
        print(f"| `{n}` | {what} | {r[n]:g} | {m[n]:g} | {'yes' if r[n] == m[n] else '**no**'} |")


if __name__ == "__main__":
    {"build": build, "rsd": rsd, "report": report}[sys.argv[1]]()
