// SPDX-License-Identifier: MIT
// T4 Q2: your own program for the ALU-nop-JALR sequence. Student writes the code.

    .text
    .globl main
    .type main, @function
main:
    addi sp, sp, -16
    sw ra, 0(sp)
    la t3, target
    li t0, 10

loop_test:
    addi a1, t3, 0
    nop
    jalr zero, 0(a1)
target:
    addi t0, t0, -1
    bnez t0, loop_test

    lw ra, 0(sp)
    li a0, 0
    addi sp, sp, 16
    ret
