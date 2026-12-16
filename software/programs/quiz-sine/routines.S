// SPDX-License-Identifier: MIT
// quiz-sine: write the routines of Problem D of the quiz here, in RV32I
// assembly. The contracts are in quiz-sine.h; the checks in main.c say what each
// routine must compute, and `make -C <task> quiz` prints what it costs.
//
// Rules: base RV32I only (no M, no CSR, no ecall: scripts/quiz-check.py reads this
// object file); a0 and a1 carry the arguments and the results; s0 to s11 and sp
// must come back as they were; a routine may call another one of this file.
// The harness gives no table: the coefficients A, B and C of quiz_sinq are yours
// to derive and to place (quiz-sine.h says how), and so is Q = 1024.
// Every routine below returns zeros, so every check fails until you replace it.

    .text

    .globl quiz_f32_to_bf16
    .type quiz_f32_to_bf16, @function
quiz_f32_to_bf16:               # a0 = the BF16 pattern of the binary32 pattern a0 (no NaN)
    srli t0, a0, 16
    andi t1, t0, 1
    li   t2, 0x7FFF
    add  t1, t1, t2
    add  a0, a0, t1
    srli a0, a0, 16
    ret
    .size quiz_f32_to_bf16, .-quiz_f32_to_bf16




    .globl quiz_fold
    .type quiz_fold, @function
quiz_fold:                      # a0 = r (0 to Q), a1 = 1 when the sine of the angle a0 is negative
    srli    t0, a0, 11
    andi    a1, t0, 1
    andi    a0, a0, 2047
    li      t1, 1024
    bge     t1, a0, quiz_fold_ret
    li      t2, 2048
    sub     a0, t2, a0
quiz_fold_ret:
    ret
    .size quiz_fold, .-quiz_fold





    .globl quiz_mulq15
    .type quiz_mulq15, @function
quiz_mulq15:                    # a0 = (a0 * a1) >> 15, unsigned, the product below 2^32
    li      t0, 0
    bgeu    a0, a1, quiz_mulq15_check
    mv      t1, a0
    mv      a0, a1
    mv      a1, t1
quiz_mulq15_check:
    beqz    a1, quiz_mulq15_done
quiz_mulq15_loop:
    andi    t1, a1, 1
    beqz    t1, quiz_mulq15_loop_skip
    add     t0, t0, a0
quiz_mulq15_loop_skip:
    andi    t1, a1, 2
    beqz    t1, quiz_mulq15_loop_skip2
    slli    t2, a0, 1
    add     t0, t0, t2
quiz_mulq15_loop_skip2:
    andi    t1, a1, 4
    beqz    t1, quiz_mulq15_loop_skip3
    slli    t2, a0, 2
    add     t0, t0, t2
quiz_mulq15_loop_skip3:
    andi    t1, a1, 8
    beqz    t1, quiz_mulq15_loop_skip4
    slli    t2, a0, 3
    add     t0, t0, t2
quiz_mulq15_loop_skip4:
    slli    a0, a0, 4
    srli    a1, a1, 4
    bnez    a1, quiz_mulq15_loop
quiz_mulq15_done:
    srli    a0, t0, 15
    ret
    .size quiz_mulq15, .-quiz_mulq15







    .globl quiz_sinq
    .type quiz_sinq, @function
quiz_sinq:                      # a0 = P(x / Q) in Q15, x = a0 from 0 to Q
    slli    t3, a0, 5

    mv      a0, t3
    mv      a1, t3
    li      t0, 0
    beqz    a1, quiz_sinq_m1_done
quiz_sinq_m1_loop:
    andi    t1, a1, 1
    beqz    t1, quiz_sinq_m1_skip1
    add     t0, t0, a0
quiz_sinq_m1_skip1:
    andi    t1, a1, 2
    beqz    t1, quiz_sinq_m1_skip2
    slli    t2, a0, 1
    add     t0, t0, t2
quiz_sinq_m1_skip2:
    andi    t1, a1, 4
    beqz    t1, quiz_sinq_m1_skip3
    slli    t2, a0, 2
    add     t0, t0, t2
quiz_sinq_m1_skip3:
    andi    t1, a1, 8
    beqz    t1, quiz_sinq_m1_skip4
    slli    t2, a0, 3
    add     t0, t0, t2
quiz_sinq_m1_skip4:
    slli    a0, a0, 4
    srli    a1, a1, 4
    bnez    a1, quiz_sinq_m1_loop
quiz_sinq_m1_done:
    srli    t4, t0, 15

    mv      a0, t4
    li      a1, 2269
    li      t0, 0
    beqz    a0, quiz_sinq_m2_done
quiz_sinq_m2_loop:
    andi    t1, a1, 1
    beqz    t1, quiz_sinq_m2_skip1
    add     t0, t0, a0
quiz_sinq_m2_skip1:
    andi    t1, a1, 2
    beqz    t1, quiz_sinq_m2_skip2
    slli    t2, a0, 1
    add     t0, t0, t2
quiz_sinq_m2_skip2:
    andi    t1, a1, 4
    beqz    t1, quiz_sinq_m2_skip3
    slli    t2, a0, 2
    add     t0, t0, t2
quiz_sinq_m2_skip3:
    andi    t1, a1, 8
    beqz    t1, quiz_sinq_m2_skip4
    slli    t2, a0, 3
    add     t0, t0, t2
quiz_sinq_m2_skip4:
    slli    a0, a0, 4
    srli    a1, a1, 4
    bnez    a1, quiz_sinq_m2_loop
quiz_sinq_m2_done:
    srli    a0, t0, 15

    li      t5, 20922
    sub     a1, t5, a0
    mv      a0, t4
    li      t0, 0
    bgeu    a0, a1, quiz_sinq_m3_check
    mv      t1, a0
    mv      a0, a1
    mv      a1, t1
quiz_sinq_m3_check:
    beqz    a1, quiz_sinq_m3_done
quiz_sinq_m3_loop:
    andi    t1, a1, 1
    beqz    t1, quiz_sinq_m3_skip1
    add     t0, t0, a0
quiz_sinq_m3_skip1:
    andi    t1, a1, 2
    beqz    t1, quiz_sinq_m3_skip2
    slli    t2, a0, 1
    add     t0, t0, t2
quiz_sinq_m3_skip2:
    andi    t1, a1, 4
    beqz    t1, quiz_sinq_m3_skip3
    slli    t2, a0, 2
    add     t0, t0, t2
quiz_sinq_m3_skip3:
    andi    t1, a1, 8
    beqz    t1, quiz_sinq_m3_skip4
    slli    t2, a0, 3
    add     t0, t0, t2
quiz_sinq_m3_skip4:
    slli    a0, a0, 4
    srli    a1, a1, 4
    bnez    a1, quiz_sinq_m3_loop
quiz_sinq_m3_done:
    srli    a0, t0, 15

    li      t5, 51421
    sub     a1, t5, a0
    mv      a0, t3
    li      t0, 0
    bgeu    a0, a1, quiz_sinq_m4_check
    mv      t1, a0
    mv      a0, a1
    mv      a1, t1
quiz_sinq_m4_check:
    beqz    a1, quiz_sinq_m4_done
quiz_sinq_m4_loop:
    andi    t1, a1, 1
    beqz    t1, quiz_sinq_m4_skip1
    add     t0, t0, a0
quiz_sinq_m4_skip1:
    andi    t1, a1, 2
    beqz    t1, quiz_sinq_m4_skip2
    slli    t2, a0, 1
    add     t0, t0, t2
quiz_sinq_m4_skip2:
    andi    t1, a1, 4
    beqz    t1, quiz_sinq_m4_skip3
    slli    t2, a0, 2
    add     t0, t0, t2
quiz_sinq_m4_skip3:
    andi    t1, a1, 8
    beqz    t1, quiz_sinq_m4_skip4
    slli    t2, a0, 3
    add     t0, t0, t2
quiz_sinq_m4_skip4:
    slli    a0, a0, 4
    srli    a1, a1, 4
    bnez    a1, quiz_sinq_m4_loop
quiz_sinq_m4_done:
    srli    a0, t0, 15
    ret
    .size quiz_sinq, .-quiz_sinq
