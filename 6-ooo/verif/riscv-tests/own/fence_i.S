# SPDX-License-Identifier: MIT
# fence.i after a store to code. Written for this project (not from riscv-tests), in the same form:
# ends with `ecall`, a0 = 0 if it passed, else (number of the failing test << 1) | 1.
# The first call of `patch` brings its line into the I$. The store changes its first instruction in the
# D$ only; fence.i writes the D$ back and empties the I$, so the next call runs the new instruction.
.text; .globl _start; _start:
  test_2: li gp, 2; jal ra, patch; li x7, 7; bne a0, x7, fail;
  test_3: li gp, 3; la t0, patch; li t1, 0x02a00513; sw t1, 0(t0); .word 0x0000100f; jal ra, patch; li x7, 42; bne a0, x7, fail;
  test_4: li gp, 4; .word 0x0000100f; jal ra, patch; li x7, 42; bne a0, x7, fail;
  bne x0, gp, pass; fail: fence; 1: beqz gp, 1b; sll gp, gp, 1; or gp, gp, 1; mv a0, gp; ecall; pass: fence; li gp, 1; li a0, 0; ecall
# 0x02a00513 is `addi a0, zero, 42`; 0x0000100f is `fence.i` (the toolchain's -march has no Zifencei).
  .align 3
patch: addi a0, zero, 7; ret
  .data
.data; .align 4
