// SPDX-License-Identifier: MIT
// T4 Q3: your own loop that reads minstret with csrr in every iteration. Student writes the code.

    .text
    .globl main
    .type main, @function

main:
    li t2, 0
    li t0, 10
test_loop:
    csrr t1, minstret
    add  t2, t2, t1
    addi t0, t0, -1
    bnez t0, test_loop

    mv a0, t2
    ret
