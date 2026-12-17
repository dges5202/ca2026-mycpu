#!/usr/bin/env python3
"""RSD retire-trace leg of the co-simulation (D-051, D-056, D-065).

For one riscv-test, run RSD's Verilator model on the test and compare, commit by commit, the
committed PC and the full 32-entry integer register file against Spike (--log-commits) run on
the same ELF. RSD's +REG_CSV_FILE writes one row per commit: cycle, pc, x0..x31, where the
register values are the state before that instruction commits.

Layout:
  - ROM 0x1000: reset stub (`j` over 0x1004, then `jr` to _env_start in RAM).
  - RAM: the test image (verif/spike/env.S built with -DRSD_END), linked at 0x80002000 so no
    test code has PC[15:0] == 0x1004 (RSD's PC_GOAL, which ends the run).
  - Test end: the trap handler jumps to _rsd_end (0x80001004, `j .`).
  - The image is written into RSD's code.hex (physical RAM starts at 0x10000); no copy loop.
"""

from __future__ import annotations

import argparse
import os
import subprocess
import sys
from pathlib import Path
from typing import List, Tuple

sys.path.insert(0, str(Path(__file__).resolve().parent))
from cosim_trace import parse_spike_log  # noqa: E402

ROOT = Path(__file__).resolve().parent.parent
RAM_BASE = 0x80000000  # RSD RAM; test code is RAM-resident
STUB_BASE = 0x1000
TEST_TEXT_BASE = 0x80002000  # see build_elf: keeps code off PC_GOAL's 0x80001004
RSD_END_ADDR = 0x80001004    # RSD PC_GOAL (low 16 bits 0x1004): `j .` end loop
RAM_PHYS_BASE = 0x10000  # RSD physical address of logical RAM_BASE
GCC = os.environ.get("GCC_PREFIX", "riscv64-unknown-elf-")
MAX_CYCLES = 2_000_000  # RSD default is 100 cycles
RSD_TB = Path(os.environ.get(
    "RSD_TB",
    ROOT / "third_party/rsd/Processor/Project/Verilator/obj_dir/VTestMain",
))

Row = Tuple[int, List[int]]  # (pc, regs[32] after the commit)


def sh(cmd: List[str], cwd: Path | None = None) -> str:
    r = subprocess.run(cmd, cwd=cwd, capture_output=True, text=True)
    if r.returncode != 0:
        raise SystemExit(f"command failed ({r.returncode}): {' '.join(cmd)}\n{r.stderr}")
    return r.stdout


SPIKE = os.environ.get("SPIKE", os.path.expanduser("~/.local/opt/spike/bin/spike"))


def build_elf(name: str, suite: str, out: Path) -> Path:
    elf = out / f"{name}.rsd.elf"
    sh([
        f"{GCC}gcc", "-march=rv32im_zicsr", "-mabi=ilp32", "-nostdlib", "-static",
        "-DRSD_END",
        # RSD stops at any commit with PC[15:0] == 0x1004 (PC_GOAL, LED_WIDTH=16). The RSD end
        # loop sits at 0x80001004, so the test code must not cover that address: start it at
        # 0x80002000 (ld_st's code spans past 0x80001004 when linked at 0x80000000).
        "-Wl,-e,_env_start", f"-Wl,-Ttext-segment={TEST_TEXT_BASE:#x}",
        f"-Wl,--section-start=.rsd_end={RSD_END_ADDR:#x}",
        "-o", str(elf),
        str(ROOT / "verif/spike/env.S"), str(ROOT / f"verif/riscv-tests/{suite}/{name}.S"),
    ], cwd=ROOT)
    return elf


def symbol(elf: Path, sym: str) -> int:
    out = sh([f"{GCC}nm", str(elf)])
    for line in out.splitlines():
        if line.endswith(f" {sym}"):
            return int(line.split()[0], 16)
    raise SystemExit(f"symbol {sym} not found in {elf}")


def image_start(elf: Path) -> int:
    """Lowest allocated section VMA = the first byte of `objcopy -O binary`."""
    vmas = []
    for line in sh([f"{GCC}objdump", "-h", str(elf)]).splitlines():
        parts = line.split()
        if len(parts) >= 6 and parts[0].isdigit():
            vmas.append(int(parts[3], 16))
    return min(v for v in vmas if v >= RAM_BASE)


def flat_image(elf: Path, out: Path) -> bytes:
    binp = out / (elf.stem + ".bin")
    sh([f"{GCC}objcopy", "-O", "binary", str(elf), str(binp)])
    data = binp.read_bytes()
    if len(data) % 4:
        data += b"\0" * (4 - len(data) % 4)
    return data


def stub_asm(entry: int) -> str:
    """Reset stub at the RSD reset vector (ROM 0x1000): jump to the test in RAM.

    The first instruction jumps over 0x1004: RSD stops at any commit whose PC low 16 bits are
    0x1004 (PC_GOAL), so nothing may commit there.
    """
    return f"""
    .section .text
    .globl _rsd_stub
_rsd_stub:
    j    2f
    nop
2:  li   t0, {entry:#x}
    jr   t0
"""


def build_code_hex(name: str, img: bytes, dst: int, entry: int, out: Path) -> Path:
    """RSD code.hex: $readmemh of 16-byte lines (4 words, highest address first) from physical 0.

    Physical 0..0xffff is ROM (reset stub at 0x1000); physical 0x10000+ is RAM at logical
    0x80000000+. The test image is placed directly in RAM, so no copy loop and no fence.i
    (self-modifying code through the D-cache was not coherent with fetch on RSD).
    """
    stub_src = out / f"{name}.stub.S"
    stub_src.write_text(stub_asm(entry))
    stub_elf = out / f"{name}.stub.elf"
    sh([
        f"{GCC}gcc", "-march=rv32im_zicsr", "-mabi=ilp32", "-nostdlib", "-static",
        "-Wl,-e,_rsd_stub", f"-Wl,-Ttext-segment={STUB_BASE:#x}",
        "-o", str(stub_elf), str(stub_src),
    ])
    stub = out / f"{name}.stub.bin"
    sh([f"{GCC}objcopy", "-O", "binary", str(stub_elf), str(stub)])
    stub_bytes = stub.read_bytes()
    assert len(stub_bytes) <= 0x100, "stub too large"
    assert dst >= RAM_BASE and dst + len(img) <= RAM_BASE + 0x40000, "image outside RSD RAM"

    phys_img = RAM_PHYS_BASE + (dst - RAM_BASE)
    mem = bytearray(phys_img + len(img))
    mem[STUB_BASE:STUB_BASE + len(stub_bytes)] = stub_bytes
    mem[phys_img:phys_img + len(img)] = img
    mem += b"\0" * (-len(mem) % 16)

    lines = []
    for i in range(len(mem) // 16):
        block = bytes(mem[16 * i:16 * i + 16])
        lines.append(f"{int.from_bytes(block, 'little'):032x}")
    hexp = out / "code.hex"
    hexp.write_text("\n".join(lines) + "\n")
    return hexp


def run_rsd(test_dir: Path) -> Path:
    csv = test_dir / "Register.csv"
    r = subprocess.run(
        [str(RSD_TB), f"+TEST_CODE={test_dir}", f"+REG_CSV_FILE={csv}", "+SHOW_SERIAL_OUT=0",
         f"+MAX_TEST_CYCLES={MAX_CYCLES}",
         # default 500: a fence.i flushes all 512 D$ lines first (about 1500 cycles without a commit)
         "+MAX_NO_COMMIT_CYCLES=100000"],
        capture_output=True, text=True, cwd=test_dir,
    )
    log = r.stdout + r.stderr
    if "Simulation result: pc_goal" not in log:
        raise SystemExit(f"RSD did not reach PC_GOAL:\n{log[-2000:]}")
    return csv


def parse_rsd_rows(path: Path) -> List[Row]:
    rows: List[Row] = []
    for line in path.read_text().splitlines():
        parts = [p.strip() for p in line.split(",") if p.strip() != ""]
        if len(parts) < 34:
            continue
        pc = int(parts[1], 16)
        regs = [int(parts[2 + i], 16) & 0xFFFFFFFF for i in range(32)]
        rows.append((pc, regs))
    return rows


def run_spike(elf: Path, out: Path) -> Path:
    """Spike --log-commits on this exact ELF (log goes to stderr), as in RiscvTestsCosimSpec."""
    log = out / f"{elf.stem}.spike.log"
    r = subprocess.run(
        [SPIKE, "--isa=rv32im_zifencei", "-m0x80000000:0x100000", "--log-commits", str(elf)],
        capture_output=True, text=True,
    )
    log.write_text(r.stderr)
    return log


def spike_states(commits) -> List[Row]:
    """Per commit: (pc, register file before that instruction), as RSD's CSV rows.

    Only the test body is compared: commits below RAM_BASE are spike's boot ROM. The env
    prologue writes x1..x31, so the replay from zero matches RSD's state at the test start.
    """
    commits = [c for c in commits if c[0] >= RAM_BASE]
    regs = [0] * 32
    out: List[Row] = []
    for pc, rd, val in commits:
        out.append((pc, list(regs)))
        if rd:
            regs[rd] = val
    return out


def ecall_pcs(elf: Path) -> set:
    """PCs of ecall instructions. Spike's --log-commits does not log an instruction that traps,
    while RSD's CSV does: the RVTEST_PASS/FAIL ecall is the one extra RSD row (D-065)."""
    out = sh([f"{GCC}objdump", "-d", str(elf)])
    return {int(l.split(":")[0], 16) for l in out.splitlines() if "\tecall" in l}


def compare(spike: List[Row], rsd: List[Row], trap_pc: int, ecalls: set) -> Tuple[bool, str]:
    # Drop the stub (before the test image starts).
    rsd = [r for r in rsd if r[0] >= RAM_BASE]
    # Golden boundary: stop before the first trap_handler commit (as RiscvTestsCosimSpec).
    cut_s = next((i for i, (pc, _) in enumerate(spike) if pc == trap_pc), len(spike))
    cut_r = next((i for i, (pc, _) in enumerate(rsd) if pc == trap_pc), len(rsd))
    s = spike[:cut_s]
    r = rsd[:cut_r]
    n = min(len(s), len(r))
    for i in range(n):
        if s[i][0] != r[i][0]:
            return False, (f"PC MISMATCH at commit #{i}: spike=0x{s[i][0]:08x} rsd=0x{r[i][0]:08x}")
        # Row 0 is the first test instruction: RSD still holds the reset stub's t0 there, and
        # the prologue's first instruction (li t0, 0) overwrites it. Only the PC is checked.
        if i > 0 and s[i][1] != r[i][1]:
            diff = [k for k in range(32) if s[i][1][k] != r[i][1][k]]
            detail = ", ".join(f"x{k}: spike=0x{s[i][1][k]:08x} rsd=0x{r[i][1][k]:08x}" for k in diff[:4])
            return False, f"REGFILE MISMATCH at commit #{i} (pc=0x{s[i][0]:08x}): {detail}"
    if len(r) == len(s) + 1 and r[-1][0] in ecalls:
        r = r[:-1]  # the trapping ecall (RVTEST_PASS/FAIL), not in spike's commit log
    if len(s) != len(r):
        return False, f"LENGTH MISMATCH: spike {len(s)} commits, rsd {len(r)} commits (first {n} match)"
    return True, f"MATCH ({n} commits, PC + 32 registers)"


def main(argv: List[str]) -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--name", required=True)
    ap.add_argument("--suite", default="rv32ui")
    ap.add_argument("--out", type=Path, default=ROOT / "build/rsd-cosim")
    args = ap.parse_args(argv)

    out = args.out / args.name
    out.mkdir(parents=True, exist_ok=True)
    elf = build_elf(args.name, args.suite, out)
    entry = symbol(elf, "_env_start")
    trap_pc = symbol(elf, "trap_handler")
    dst = image_start(elf)
    img = flat_image(elf, out)
    build_code_hex(args.name, img, dst, entry, out)
    spike_log = run_spike(elf, out)
    csv = run_rsd(out)

    spike = spike_states(parse_spike_log(spike_log))
    rsd = parse_rsd_rows(csv)
    ok, msg = compare(spike, rsd, trap_pc, ecall_pcs(elf))
    print(f"{args.name}: {msg}")
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
