#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
"""Random programs with traps, for scripts/golden-cosim.sh.

  scripts/golden-random.py <directory> [programs, default 8] [first seed, default 1] [--length N] [--no-irq]

Writes <directory>/random<seed>.elf. A program is a list of random pieces that run a few hundred times, from different fetch
alignments: ALU, mul and div; loads and stores that overlap partly; branches that are hard to predict; calls; and what the
benchmarks have little of: misaligned accesses and jumps, accesses where there is no memory, illegal words, ecall, ebreak,
CSR instructions (some of them illegal), device accesses, fence.i, and timer and software interrupts. Few registers are used,
so that a trapping instruction and the younger ones that are flushed with it often write the same one.
"""
import argparse
import os
import pathlib
import random
import subprocess

a = argparse.ArgumentParser()
a.add_argument("dir")
a.add_argument("n", nargs="?", type=int, default=8)
a.add_argument("seed", nargs="?", type=int, default=1)
a.add_argument("--length", type=int, default=400)
a.add_argument("--no-irq", action="store_true")
a = a.parse_args()
gcc = os.environ.get("GCC_PREFIX", "riscv64-unknown-elf-") + "gcc"
out = pathlib.Path(a.dir)
out.mkdir(parents=True, exist_ok=True)

# s0: data, s1: CLINT, s2: rounds left, s3: SimCtrl, s4: random state, s5: address without memory; t5, t6: the handler's
R = ["a0", "a1", "a2", "a3", "a4", "t0"]
HEAD = """
  .option norelax
  .option norvc
  .globl _start
_start:
  la t0, handler
  csrw mtvec, t0
  la s0, data + 256
  li s1, 0x02000000
  li s3, 0x10001000
  li s4, {seed}
  li s5, 0x40000000
  li s2, {rounds}
  li sp, 0x80300000
{regs}
{irq}
round:
"""
TAIL = """
  addi s2, s2, -1
  beqz s2, done
  la t1, round
  jr t1
done:
  csrw mie, zero
  sw zero, 0(s3)
1: j 1b
  .balign 16
leaf:
  add a0, a0, a1
  ret
  .balign 64
handler:
  csrr t5, mcause
  bltz t5, irq
  csrr t6, mepc
  addi t5, t5, 0
  beqz t5, fetch
  addi t6, t6, 4
  csrw mepc, t6
  csrr t6, mtval
  mret
fetch:                  # a jump to a misaligned target: mepc is the jump
  addi t6, t6, 4
  csrw mepc, t6
  mret
irq:
  slli t5, t5, 1
  addi t5, t5, -6
  beqz t5, soft
  li t5, 0x0200bff8     # the next timer interrupt
  lw t6, 0(t5)
  andi t5, s4, 255
  add t6, t6, t5
  addi t6, t6, 300
  li t5, 0x02004000
  sw t6, 0(t5)
  mret
soft:
  sw zero, 0(s1)
  mret
  .data
  .balign 64
data:
"""


def piece(r, k):
    x, y, z = (r.choice(R) for _ in range(3))
    off = r.randrange(0, 64)
    dep = r.choice([f"addi {x}, {x}, {r.randrange(-9, 9)}", f"add {y}, {x}, {z}", f"sw {x}, {r.randrange(16) * 4}(s0)", "nop"])
    load = {"lw": 4, "lh": 2, "lhu": 2, "lb": 1, "lbu": 1}
    store = {"sw": 4, "sh": 2, "sb": 1}
    kind = r.choices(
        ["alu", "imm", "mul", "div", "load", "store", "branch", "call", "bad_load", "bad_store", "no_load", "no_store", "ecall",
         "illegal", "csr", "bad_csr", "dev_load", "dev_store", "bad_jump", "fencei", "soft", "wfi"],
        [14, 10, 5, 2, 14, 12, 12, 2, 3, 2, 2, 2, 2, 1, 2, 1, 3, 2, 1, .3, 1, .3])[0]
    if kind == "alu":
        return [f"{r.choice(['add', 'sub', 'xor', 'and', 'or', 'sltu', 'sll', 'sra'])} {x}, {y}, {z}"]
    if kind == "imm":
        return [f"{r.choice(['addi', 'xori', 'andi', 'slti'])} {x}, {y}, {r.randrange(-2048, 2048)}"]
    if kind == "mul":
        return [f"{r.choice(['mul', 'mulh', 'mulhu', 'mulhsu'])} {x}, {y}, {z}", dep]
    if kind == "div":
        return [f"{r.choice(['div', 'divu', 'rem', 'remu'])} {x}, {y}, {z}", dep]
    if kind in ("load", "bad_load"):
        op = r.choice(list(load) if kind == "load" else ["lw", "lh", "lhu"])
        off = off // load[op] * load[op] + (r.randrange(1, load[op]) if kind == "bad_load" else 0)
        return [f"{op} {x}, {off}(s0)", dep]
    if kind in ("store", "bad_store"):
        op = r.choice(list(store) if kind == "store" else ["sw", "sh"])
        off = off // store[op] * store[op] + (r.randrange(1, store[op]) if kind == "bad_store" else 0)
        return [f"{op} {x}, {off}(s0)"]
    if kind == "branch":  # on a bit of a linear congruential generator, over 0 to 6 pieces
        skip = [i for _ in range(r.randrange(0, 4)) for i in piece(r, f"{k}_")] if "_" not in str(k) else []
        new = ["li t1, 1103515245", "mul s4, s4, t1", "addi s4, s4, 1235"] if r.random() < .6 else []
        return new + [f"srli t1, s4, {r.randrange(12, 30)}", "andi t1, t1, 1", f"{r.choice(['beqz', 'bnez'])} t1, 1f", *skip, "1:"]
    if kind == "call":
        return ["call leaf"]
    if kind == "no_load":
        return [f"{r.choice(['lw', 'lb', 'lhu'])} {x}, {off // 4 * 4}(s5)", dep]
    if kind == "no_store":
        return [f"{r.choice(['sw', 'sb'])} {x}, {off // 4 * 4}(s5)"]
    if kind == "ecall":
        return [r.choice(["ecall", "ebreak"]), dep]
    if kind == "illegal":
        return [".word 0xffffffff", dep]
    if kind == "csr":
        return [r.choice([f"csrrw {x}, mscratch, {y}", f"csrrs {x}, mscratch, {y}", f"csrr {x}, mcause", f"csrr {x}, minstret",
                          f"csrrwi {x}, mcountinhibit, {r.choice([0, 4])}", f"csrrw {x}, minstret, {y}", f"csrr {x}, mcycle",
                          f"csrrc {x}, mscratch, {y}", f"csrr {x}, mepc"]), dep]
    if kind == "bad_csr":
        return [f"csrrw {x}, {r.choice(['cycle', '0x7c0', 'instret', '0x180'])}, {y}", dep]
    if kind == "dev_load":
        return [r.choice([f"lw {x}, 0(s1)", f"lw {x}, 12(s3)", f"lw {x}, 8(s3)"]), dep]
    if kind == "dev_store":
        return [f"sw {x}, 24(s3)" if r.random() < .2 else f"li t1, 0x02004004", "sw zero, 0(t1)" if r.random() < .5 else "nop"]
    if kind == "bad_jump":
        return [f"la t1, 1f + 2", f"jalr {x}, 0(t1)", dep, "1:"]
    if kind == "soft":
        return [] if a.no_irq else ["li t1, 1", "sw t1, 0(s1)"]
    if kind == "fencei":
        return ["fence.i"]
    return [] if a.no_irq else ["wfi"]


for seed in range(a.seed, a.seed + a.n):
    r = random.Random(seed)
    regs = "\n".join(f"  li {x}, {r.getrandbits(32)}" for x in R)
    irq = "" if a.no_irq else """  li t1, 0x02004000
  li t0, 2000
  sw t0, 0(t1)
  sw zero, 4(t1)
  li t0, 0x88
  csrw mie, t0
  csrsi mstatus, 8"""
    body = "\n".join("  " + i for k in range(a.length) for i in piece(r, k))
    data = "\n".join(f"  .word {r.getrandbits(32)}" for _ in range(256))
    src = out / f"random{seed}.S"
    src.write_text(HEAD.format(seed=r.getrandbits(31) | 1, rounds=20, regs=regs, irq=irq) + body + TAIL + data + "\n")
    subprocess.run([gcc, "-march=rv32im_zicsr_zifencei", "-mabi=ilp32", "-nostdlib", "-static", "-Wl,-Ttext=0x80000000",
                    "-Wl,--nmagic", "-Wl,--build-id=none", "-o", src.with_suffix(".elf"), src], check=True)
