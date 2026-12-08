#!/usr/bin/env python3
"""Extract RSD TestMain counter block from a verilator.log (or make log)."""

from __future__ import annotations

import argparse
import json
import re
import sys
from pathlib import Path

PATTERNS = {
    "ic_miss": r"Num of I\$ misses:\s+(\d+)",
    "d_load_miss": r"Num of D\$ load misses:\s+(\d+)",
    "d_store_miss": r"Num of D\$ store misses:\s+(\d+)",
    "mem_dep_miss": r"Num of memory dependency prediction misses:\s+(\d+)",
    "slf_fail": r"Num of store-load-forwarding misses:\s+(\d+)",
    "br_miss": r"Num of branch prediction misses:\s+(\d+)",
    "br_miss_decode": r"Num of branch prediction misses detected on decode:\s+(\d+)",
    "commits": r"Num of committed RISC-V-ops:\s+(\d+)",
    "uops": r"Num of committed micro-ops:\s+(\d+)",
    "ipc_insn": r"IPC \(RISC-V instruction\):\s+([0-9.]+)",
    "ipc_uop": r"IPC \(micro-op\):\s+([0-9.]+)",
    "cycles": r"Elapsed cycles:\s+(\d+)",
    "max_no_commit": r"Max consecutive no-commit cycles:\s+(\d+)",
    "result": r"Simulation result:\s+(\S+)",
}

BENCH_PATTERNS = {
    "coremark_mhz": r"CoreMark/MHz:\s+([0-9.]+)\s+\((\d+) iterations,\s+(\d+) cycles",
    "dhrystone_dmips_mhz": r"Dhrystone DMIPS/MHz:\s+([0-9.]+)\s+\((\d+) iterations,\s+(\d+) cycles",
    "rsd_bench_serial": r"RSD benchmark: iterations=(\d+) cycles=0x([0-9a-fA-F]+)",
    "rsd_bench_serial_ipc": (
        r"RSD benchmark: iterations=(\d+) cycles=0x([0-9a-fA-F]+) instret=0x([0-9a-fA-F]+)"
    ),
    "fair_ipc_line": r"Fair IPC \(Δminstret/Δmcycle\):\s+([0-9.]+)\s+\((\d+) instret,\s+(\d+) cycles\)",
}


def grab_int(text: str, pat: str) -> int | None:
    m = re.search(pat, text)
    return int(m.group(1)) if m else None


def grab_float(text: str, pat: str) -> float | None:
    m = re.search(pat, text)
    return float(m.group(1)) if m else None


def extract(text: str) -> dict:
    out: dict = {}
    for key, pat in PATTERNS.items():
        if key.startswith("ipc_") or key == "result":
            if key == "result":
                m = re.search(pat, text)
                out[key] = m.group(1) if m else None
            else:
                out[key] = grab_float(text, pat)
        else:
            out[key] = grab_int(text, pat)

    m = re.search(BENCH_PATTERNS["coremark_mhz"], text)
    if m:
        out["score_kind"] = "CoreMark/MHz"
        out["score"] = float(m.group(1))
        out["timed_iters"] = int(m.group(2))
        out["timed_cycles"] = int(m.group(3))
    m = re.search(BENCH_PATTERNS["dhrystone_dmips_mhz"], text)
    if m:
        out["score_kind"] = "DMIPS/MHz"
        out["score"] = float(m.group(1))
        out["timed_iters"] = int(m.group(2))
        out["timed_cycles"] = int(m.group(3))
    m = re.search(BENCH_PATTERNS["rsd_bench_serial_ipc"], text)
    if m:
        out["serial_iters"] = int(m.group(1))
        out["serial_cycles"] = int(m.group(2), 16)
        out["serial_instret"] = int(m.group(3), 16)
        if out["serial_cycles"]:
            out["fair_ipc"] = out["serial_instret"] / out["serial_cycles"]
    else:
        m = re.search(BENCH_PATTERNS["rsd_bench_serial"], text)
        if m:
            out["serial_iters"] = int(m.group(1))
            out["serial_cycles"] = int(m.group(2), 16)
    m = re.search(BENCH_PATTERNS["fair_ipc_line"], text)
    if m:
        out["fair_ipc"] = float(m.group(1))
        out["serial_instret"] = int(m.group(2))
        out["serial_cycles"] = int(m.group(3))

    commits = out.get("commits")
    if commits:
        for src, dst in (
            ("br_miss", "br_mpki"),
            ("br_miss_decode", "br_decode_mpki"),
            ("ic_miss", "ic_mpki"),
        ):
            v = out.get(src)
            out[dst] = (1000.0 * v / commits) if v is not None else None
    return out


def fmt_table_row(name: str, d: dict) -> str:
    def n(x):
        return "—" if x is None else str(x)

    def f(x, dig=3):
        return "—" if x is None else f"{x:.{dig}f}"

    return (
        f"| {name} | {n(d.get('commits'))} | {n(d.get('cycles'))} | {f(d.get('ipc_insn'), 6)} | "
        f"{n(d.get('br_miss'))} | {f(d.get('br_mpki'))} | {n(d.get('br_miss_decode'))} | "
        f"{f(d.get('br_decode_mpki'))} | {n(d.get('ic_miss'))} | {f(d.get('ic_mpki'))} |"
    )


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("logs", nargs="+", type=Path, help="verilator.log / make.log paths")
    ap.add_argument("--json", action="store_true", help="print JSON instead of markdown row(s)")
    ap.add_argument("--name", action="append", default=[], help="row name per log (optional)")
    args = ap.parse_args()

    rows = []
    for i, path in enumerate(args.logs):
        text = path.read_text(errors="ignore")
        data = extract(text)
        data["file"] = str(path)
        name = args.name[i] if i < len(args.name) else path.stem
        data["name"] = name
        rows.append(data)

    if args.json:
        json.dump(rows if len(rows) > 1 else rows[0], sys.stdout, indent=2)
        sys.stdout.write("\n")
        return 0

    print(
        "| Workload | commits | cycles | IPC (whole-sim) | br miss | br MPKI | br@decode | "
        "br@decode MPKI | I$ miss | I$ MPKI |"
    )
    print("|----------|---------|--------|-----------------|---------|---------|-----------|"
          "----------------|---------|---------|")
    for d in rows:
        print(fmt_table_row(d["name"], d))
    print()
    print(
        "Notes: MPKI = 1000 * events / committed RISC-V ops (whole simulation, includes boot). "
        "Not the timed-region fair IPC protocol."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
