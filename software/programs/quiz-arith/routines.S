// SPDX-License-Identifier: MIT
// quiz-arith: write the routines of Problem C of the quiz here, in RV32I
// assembly. The contracts are in quiz-arith.h; the checks in main.c say what each
// routine must compute, and `make -C <task> quiz` prints what it costs.
//
// Rules: base RV32I only (no M, no CSR, no ecall: scripts/quiz-check.py reads this
// object file); a0 and a1 carry the arguments and the results; s0 to s11 and sp
// must come back as they were; a routine may call another one of this file.
// Every routine below returns zeros, so every check fails until you replace it.

    .text

    .globl quiz_mulu
    .type quiz_mulu, @function
quiz_mulu:                      # a0 = a * b modulo 2^32, a = a0, b = a1
    bgeu    a0, a1, mul_go
    addi    t1, a0, 0
    addi    a0, a1, 0
    addi    a1, t1, 0

mul_go:
    addi    t0, x0, 0
    beq     a1, x0, mul_done

mul_loop:
    andi    t1, a1, 0xF
    beq     t1, x0, mul_shift4

    slli    t2, t1, 4
    slli    t1, t1, 3
    add     t1, t1, t2
    auipc   t2, 0
    add     t2, t2, t1
    jalr    x0, t2, -12

case_1:
    add     t0, t0, a0
    jal     x0, mul_shift4
    addi    x0, x0, 0
    addi    x0, x0, 0
    addi    x0, x0, 0
    addi    x0, x0, 0

case_2:
    slli    t2, a0, 1
    add     t0, t0, t2
    jal     x0, mul_shift4
    addi    x0, x0, 0
    addi    x0, x0, 0
    addi    x0, x0, 0

case_3:
    slli    t2, a0, 1
    add     t0, t0, a0
    add     t0, t0, t2
    jal     x0, mul_shift4
    addi    x0, x0, 0
    addi    x0, x0, 0

case_4:
    slli    t2, a0, 2
    add     t0, t0, t2
    jal     x0, mul_shift4
    addi    x0, x0, 0
    addi    x0, x0, 0
    addi    x0, x0, 0

case_5:
    slli    t2, a0, 2
    add     t0, t0, a0
    add     t0, t0, t2
    jal     x0, mul_shift4
    addi    x0, x0, 0
    addi    x0, x0, 0

case_6:
    slli    t2, a0, 2
    slli    t3, a0, 1
    add     t0, t0, t2
    add     t0, t0, t3
    jal     x0, mul_shift4
    addi    x0, x0, 0

case_7:
    slli    t2, a0, 3
    sub     t2, t2, a0
    add     t0, t0, t2
    jal     x0, mul_shift4
    addi    x0, x0, 0
    addi    x0, x0, 0

case_8:
    slli    t2, a0, 3
    add     t0, t0, t2
    jal     x0, mul_shift4
    addi    x0, x0, 0
    addi    x0, x0, 0
    addi    x0, x0, 0

case_9:
    slli    t2, a0, 3
    add     t0, t0, a0
    add     t0, t0, t2
    jal     x0, mul_shift4
    addi    x0, x0, 0
    addi    x0, x0, 0

case_10:
    slli    t2, a0, 3
    slli    t3, a0, 1
    add     t0, t0, t2
    add     t0, t0, t3
    jal     x0, mul_shift4
    addi    x0, x0, 0

case_11:
    slli    t2, a0, 3
    slli    t3, a0, 1
    add     t0, t0, a0
    add     t0, t0, t2
    add     t0, t0, t3
    jal     x0, mul_shift4

case_12:
    slli    t2, a0, 3
    slli    t3, a0, 2
    add     t0, t0, t2
    add     t0, t0, t3
    jal     x0, mul_shift4
    addi    x0, x0, 0

case_13:
    slli    t2, a0, 3
    slli    t3, a0, 2
    add     t0, t0, a0
    add     t0, t0, t2
    add     t0, t0, t3
    jal     x0, mul_shift4

case_14:
    slli    t2, a0, 4
    slli    t3, a0, 1
    sub     t2, t2, t3
    add     t0, t0, t2
    jal     x0, mul_shift4
    addi    x0, x0, 0

case_15:
    slli    t2, a0, 4
    sub     t2, t2, a0
    add     t0, t0, t2
    jal     x0, mul_shift4
    addi    x0, x0, 0
    addi    x0, x0, 0

mul_shift4:
    slli    a0, a0, 4
    srli    a1, a1, 4
    bne     a1, x0, mul_loop

mul_done:
    addi    a0, t0, 0
    jalr    x0, ra, 0
    .size quiz_mulu, .-quiz_mulu




    .globl quiz_qmul15
    .type quiz_qmul15, @function
quiz_qmul15:                    # a0 = round((a * b) / 2^15) in Q15, 0 Stack usage
    xor     t4, a0, a1
    bge     a0, x0, q_abs_b
    sub     a0, x0, a0
q_abs_b:
    bge     a1, x0, q_swap
    sub     a1, x0, a1

q_swap:
    bgeu    a0, a1, q_mul_go
    addi    t1, a0, 0
    addi    a0, a1, 0
    addi    a1, t1, 0

q_mul_go:
    addi    t0, x0, 0
    beq     a1, x0, q_mul_done

q_mul_loop:
    andi    t1, a1, 0xF
    beq     t1, x0, q_shift4

    slli    t2, t1, 4
    slli    t1, t1, 3
    add     t1, t1, t2
    auipc   t2, 0
    add     t2, t2, t1
    jalr    x0, t2, -12

q_case_1:
    add     t0, t0, a0
    jal     x0, q_shift4
    addi    x0, x0, 0
    addi    x0, x0, 0
    addi    x0, x0, 0
    addi    x0, x0, 0

q_case_2:
    slli    t2, a0, 1
    add     t0, t0, t2
    jal     x0, q_shift4
    addi    x0, x0, 0
    addi    x0, x0, 0
    addi    x0, x0, 0

q_case_3:
    slli    t2, a0, 1
    add     t0, t0, a0
    add     t0, t0, t2
    jal     x0, q_shift4
    addi    x0, x0, 0
    addi    x0, x0, 0

q_case_4:
    slli    t2, a0, 2
    add     t0, t0, t2
    jal     x0, q_shift4
    addi    x0, x0, 0
    addi    x0, x0, 0
    addi    x0, x0, 0

q_case_5:
    slli    t2, a0, 2
    add     t0, t0, a0
    add     t0, t0, t2
    jal     x0, q_shift4
    addi    x0, x0, 0
    addi    x0, x0, 0

q_case_6:
    slli    t2, a0, 2
    slli    t3, a0, 1
    add     t0, t0, t2
    add     t0, t0, t3
    jal     x0, q_shift4
    addi    x0, x0, 0

q_case_7:
    slli    t2, a0, 3
    sub     t2, t2, a0
    add     t0, t0, t2
    jal     x0, q_shift4
    addi    x0, x0, 0
    addi    x0, x0, 0

q_case_8:
    slli    t2, a0, 3
    add     t0, t0, t2
    jal     x0, q_shift4
    addi    x0, x0, 0
    addi    x0, x0, 0
    addi    x0, x0, 0

q_case_9:
    slli    t2, a0, 3
    add     t0, t0, a0
    add     t0, t0, t2
    jal     x0, q_shift4
    addi    x0, x0, 0
    addi    x0, x0, 0

q_case_10:
    slli    t2, a0, 3
    slli    t3, a0, 1
    add     t0, t0, t2
    add     t0, t0, t3
    jal     x0, q_shift4
    addi    x0, x0, 0

q_case_11:
    slli    t2, a0, 3
    slli    t3, a0, 1
    add     t0, t0, a0
    add     t0, t0, t2
    add     t0, t0, t3
    jal     x0, q_shift4

q_case_12:
    slli    t2, a0, 3
    slli    t3, a0, 2
    add     t0, t0, t2
    add     t0, t0, t3
    jal     x0, q_shift4
    addi    x0, x0, 0

q_case_13:
    slli    t2, a0, 3
    slli    t3, a0, 2
    add     t0, t0, a0
    add     t0, t0, t2
    add     t0, t0, t3
    jal     x0, q_shift4

q_case_14:
    slli    t2, a0, 4
    slli    t3, a0, 1
    sub     t2, t2, t3
    add     t0, t0, t2
    jal     x0, q_shift4
    addi    x0, x0, 0

q_case_15:
    slli    t2, a0, 4
    sub     t2, t2, a0
    add     t0, t0, t2
    jal     x0, q_shift4
    addi    x0, x0, 0
    addi    x0, x0, 0

q_shift4:
    slli    a0, a0, 4
    srli    a1, a1, 4
    bne     a1, x0, q_mul_loop

q_mul_done:
    lui     t1, 4
    add     a0, t0, t1
    srli    a0, a0, 15
    bge     t4, x0, q_ret
    sub     a0, x0, a0
q_ret:
    jalr    x0, ra, 0
    .size quiz_qmul15, .-quiz_qmul15




    .globl quiz_udivmod
    .type quiz_udivmod, @function
quiz_udivmod:                   # a0 = n, a1 = d (d != 0) -> a0 = n / d, a1 = n % d
    bltu    a0, a1, udiv_less

    li      t0, 0
    li      t1, 1

    srli    t2, a0, 16
    bgtu    a1, t2, udiv_a8
    slli    a1, a1, 16
    addi    t1, t1, 16

udiv_a8:
    srli    t2, a0, 8
    bgtu    a1, t2, udiv_a4
    slli    a1, a1, 8
    addi    t1, t1, 8

udiv_a4:
    srli    t2, a0, 4
    bgtu    a1, t2, udiv_a2
    slli    a1, a1, 4
    addi    t1, t1, 4

udiv_a2:
    srli    t2, a0, 2
    bgtu    a1, t2, udiv_a1
    slli    a1, a1, 2
    addi    t1, t1, 2

udiv_a1:
    srli    t2, a0, 1
    bgtu    a1, t2, udiv_loop_prep
    slli    a1, a1, 1
    addi    t1, t1, 1

udiv_loop_prep:
    andi    t2, t1, 3
    beqz    t2, udiv_main4

udiv_rem_loop:
    slli    t0, t0, 1
    bltu    a0, a1, udiv_rem_skip
    sub     a0, a0, a1
    ori     t0, t0, 1
udiv_rem_skip:
    srli    a1, a1, 1
    addi    t2, t2, -1
    bnez    t2, udiv_rem_loop

    srli    t1, t1, 2
    beqz    t1, udiv_done
    j       udiv_step4

udiv_main4:
    srli    t1, t1, 2

udiv_step4:
    slli    t0, t0, 1
    bltu    a0, a1, udiv_b2
    sub     a0, a0, a1
    ori     t0, t0, 1
udiv_b2:
    srli    a1, a1, 1

    slli    t0, t0, 1
    bltu    a0, a1, udiv_b3
    sub     a0, a0, a1
    ori     t0, t0, 1
udiv_b3:
    srli    a1, a1, 1

    slli    t0, t0, 1
    bltu    a0, a1, udiv_b4
    sub     a0, a0, a1
    ori     t0, t0, 1
udiv_b4:
    srli    a1, a1, 1

    slli    t0, t0, 1
    bltu    a0, a1, udiv_b_end
    sub     a0, a0, a1
    ori     t0, t0, 1
udiv_b_end:
    srli    a1, a1, 1

    addi    t1, t1, -1
    bnez    t1, udiv_step4

udiv_done:
    mv      a1, a0
    mv      a0, t0
    ret

udiv_less:
    mv      a1, a0
    li      a0, 0
    ret
    .size quiz_udivmod, .-quiz_udivmod




    .globl quiz_isqrt
    .type quiz_isqrt, @function
quiz_isqrt:                         # a0 = floor(sqrt(x)), a1 = x - a0 * a0
    lui     t2, 0x10                # 0x00010000 (2^16)
    bltu    a0, t2, sqrt_lo16

    lui     t1, 0x40000             # 4^15 = 0x40000000
    lui     t2, 0x1000              # 0x01000000 (2^24)
    bgeu    a0, t2, sqrt_fit
    srli    t1, t1, 8               # 4^11
    j       sqrt_fit

sqrt_lo16:
    li      t2, 256                 # 0x00000100 (2^8)
    bltu    a0, t2, sqrt_lo8
    lui     t1, 0x4                 # 4^7 = 0x00004000
    j       sqrt_fit

sqrt_lo8:
    li      t1, 64                  # 4^3 = 64
    bgeu    a0, t1, sqrt_first
    li      t1, 16                  # 4^2 = 16
    bgeu    a0, t1, sqrt_first
    li      t1, 4                   # 4^1 = 4
    bgeu    a0, t1, sqrt_first

    beqz    a0, sqrt_zero
    addi    a1, a0, -1
    li      a0, 1
    ret

sqrt_fit:
    bgeu    a0, t1, sqrt_first
    srli    t1, t1, 2
    bgeu    a0, t1, sqrt_first
    srli    t1, t1, 2
    bgeu    a0, t1, sqrt_first
    srli    t1, t1, 2

sqrt_first:
    sub     a0, a0, t1
    mv      t0, t1
    srli    t1, t1, 2
    beqz    t1, sqrt_done

sqrt_go:
    add     t2, t0, t1
    srli    t0, t0, 1
    bltu    a0, t2, sqrt_s2
    sub     a0, a0, t2
    add     t0, t0, t1

sqrt_s2:
    srli    t1, t1, 2
    beqz    t1, sqrt_done

    add     t2, t0, t1
    srli    t0, t0, 1
    bltu    a0, t2, sqrt_next
    sub     a0, a0, t2
    add     t0, t0, t1

sqrt_next:
    srli    t1, t1, 2
    bnez    t1, sqrt_go

sqrt_done:
    mv      a1, a0
    mv      a0, t0
    ret

sqrt_zero:
    li      a1, 0
    ret
    .size quiz_isqrt, .-quiz_isqrt


    .globl quiz_smin
    .type quiz_smin, @function
quiz_smin:                      # a0 = the smaller of a0 and a1 (signed)
    slt     t0, a0, a1
    sub     t0, x0, t0
    xor     t1, a0, a1
    and     t1, t1, t0
    xor     a0, a1, t1
    ret
    .size quiz_smin, .-quiz_smin





    .globl quiz_clz5
    .type quiz_clz5, @function
quiz_clz5:                      # a0 = leading zeros of a0 (a0 != 0)
    lui     t0, 0x10
    bltu    a0, t0, less_16

    lui     t0, 0x1000
    bltu    a0, t0, less_24

    lui     t0, 0x10000
    bltu    a0, t0, less_28
    lui     t0, 0x40000
    bltu    a0, t0, less_30
    srli    t0, a0, 31
    xori    a0, t0, 1
    ret

less_30:
    lui     t0, 0x20000
    sltu    a0, a0, t0
    addi    a0, a0, 2
    ret

less_28:
    lui     t0, 0x4000
    bltu    a0, t0, less_26
    lui     t0, 0x8000
    sltu    a0, a0, t0
    addi    a0, a0, 4
    ret

less_26:
    lui     t0, 0x2000
    sltu    a0, a0, t0
    addi    a0, a0, 6
    ret

less_24:
    lui     t0, 0x100
    bltu    a0, t0, less_20
    lui     t0, 0x400
    bltu    a0, t0, less_22
    lui     t0, 0x800
    sltu    a0, a0, t0
    addi    a0, a0, 8
    ret

less_22:
    lui     t0, 0x200
    sltu    a0, a0, t0
    addi    a0, a0, 10
    ret

less_20:
    lui     t0, 0x40
    bltu    a0, t0, less_18
    lui     t0, 0x80
    sltu    a0, a0, t0
    addi    a0, a0, 12
    ret

less_18:
    lui     t0, 0x20
    sltu    a0, a0, t0
    addi    a0, a0, 14
    ret

less_16:
    addi    t0, x0, 256
    bltu    a0, t0, less_8

    lui     t0, 0x1
    bltu    a0, t0, less_12
    lui     t0, 0x4
    bltu    a0, t0, less_14
    lui     t0, 0x8
    sltu    a0, a0, t0
    addi    a0, a0, 16
    ret

less_14:
    lui     t0, 0x2
    sltu    a0, a0, t0
    addi    a0, a0, 18
    ret

less_12:
    addi    t0, x0, 1024
    bltu    a0, t0, less_10
    lui     t0, 0x1
    srli    t0, t0, 1
    sltu    a0, a0, t0
    addi    a0, a0, 20
    ret

less_10:
    addi    t0, x0, 512
    sltu    a0, a0, t0
    addi    a0, a0, 22
    ret

less_8:
    addi    t0, x0, 16
    bltu    a0, t0, less_4
    addi    t0, x0, 64
    bltu    a0, t0, less_6
    addi    t0, x0, 128
    sltu    a0, a0, t0
    addi    a0, a0, 24
    ret

less_6:
    addi    t0, x0, 32
    sltu    a0, a0, t0
    addi    a0, a0, 26
    ret

less_4:
    addi    t0, x0, 4
    bltu    a0, t0, less_2
    addi    t0, x0, 8
    sltu    a0, a0, t0
    addi    a0, a0, 28
    ret

less_2:
    sltiu   a0, a0, 2
    addi    a0, a0, 30
    ret
    .size quiz_clz5, .-quiz_clz5
