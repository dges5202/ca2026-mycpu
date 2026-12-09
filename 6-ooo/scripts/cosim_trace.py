#!/usr/bin/env python3
"""Parse and compare per-commit retire traces from Spike (--log-commits), RSD (+REG_CSV_FILE),
and (later) MyCPU DUT.

Normalized commit record: (pc: int, rd: int, val: int)
  - rd == 0 means no architectural integer register write (or write to x0, ignored).
"""
from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path
from typing import Iterator, List, Tuple

Commit = Tuple[int, int, int]  # (pc, rd, val)

# Spike --log-commits line examples:
#   core   0: 3 0x800000b8 (0x00200193) x3  0x00000002
#   core   0: 3 0x800000a0 (0x0180006f)
_SPIKE_RE = re.compile(
    r"^core\s+\d+:\s+\d+\s+0x([0-9a-fA-F]+)\s+\(0x[0-9a-fA-F]+\)(.*)$"
)
_SPIKE_RD_RE = re.compile(r"\bx(\d+)\s+0x([0-9a-fA-F]+)")


def parse_spike_log(path: Path) -> List[Commit]:
    commits: List[Commit] = []
    with path.open("r", encoding="utf-8", errors="replace") as f:
        for line in f:
            m = _SPIKE_RE.match(line.strip())
            if not m:
                continue
            pc = int(m.group(1), 16)
            rest = m.group(2)
            rd, val = 0, 0
            rm = _SPIKE_RD_RE.search(rest)
            if rm:
                r = int(rm.group(1))
                if r != 0:
                    rd = r
                    val = int(rm.group(2), 16) & 0xFFFFFFFF
            commits.append((pc, rd, val))
    return commits


def parse_rsd_csv(path: Path) -> List[Commit]:
    """Parse RSD +REG_CSV_FILE: cycle, pc, x0, x1, ..., x31."""
    commits: List[Commit] = []
    prev_regs = [0] * 32
    with path.open("r", encoding="utf-8", errors="replace") as f:
        for line in f:
            parts = [p.strip() for p in line.strip().split(",") if p.strip() != ""]
            if len(parts) < 34:
                continue
            pc = int(parts[1], 16)
            regs = [int(parts[2 + i], 16) & 0xFFFFFFFF for i in range(32)]
            rd, val = 0, 0
            for i in range(1, 32):
                if regs[i] != prev_regs[i]:
                    rd = i
                    val = regs[i]
                    break
            prev_regs = regs
            commits.append((pc, rd, val))
    return commits


def compare_streams(
    a: List[Commit], b: List[Commit], name_a: str = "A", name_b: str = "B"
) -> Tuple[bool, str]:
    n = min(len(a), len(b))
    for i in range(n):
        if a[i] != b[i]:
            pa, ra, va = a[i]
            pb, rb, vb = b[i]
            return (
                False,
                f"MISMATCH at commit #{i}: "
                f"{name_a}=(pc=0x{pa:08x}, x{ra}=0x{va:08x}) vs "
                f"{name_b}=(pc=0x{pb:08x}, x{rb}=0x{vb:08x})",
            )
    if len(a) != len(b):
        return (
            False,
            f"LENGTH MISMATCH: {name_a} has {len(a)} commits, {name_b} has {len(b)} commits "
            f"(first {n} match)",
        )
    return True, f"MATCH ({n} commits)"


def _load(fmt: str, path: Path) -> List[Commit]:
    if fmt == "spike":
        return parse_spike_log(path)
    if fmt == "rsd":
        return parse_rsd_csv(path)
    raise ValueError(f"Unknown format: {fmt}")


def main(argv: List[str]) -> int:
    ap = argparse.ArgumentParser(description="Parse and compare retire traces")
    ap.add_argument("--a-fmt", choices=["spike", "rsd"], required=True)
    ap.add_argument("--a", type=Path, required=True)
    ap.add_argument("--b-fmt", choices=["spike", "rsd"], required=True)
    ap.add_argument("--b", type=Path, required=True)
    args = ap.parse_args(argv)

    sa = _load(args.a_fmt, args.a)
    sb = _load(args.b_fmt, args.b)
    ok, msg = compare_streams(sa, sb, args.a_fmt, args.b_fmt)
    print(msg)
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
