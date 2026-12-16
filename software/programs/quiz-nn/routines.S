// SPDX-License-Identifier: MIT
// quiz-nn: write the routines of Problem E of the quiz here, in RV32I assembly.
// The contracts are in quiz-nn.h; the checks in main.c say what each routine
// must compute, and `make -C <task> quiz` prints what it costs.
//
// Rules: base RV32I only (no M, no CSR, no ecall: scripts/quiz-check.py reads this
// object file); a0 and a1 carry the arguments and the results; s0 to s11 and sp
// must come back as they were; a routine may call another one of this file.
// quiz_states (the array of states) is defined by main.c: use
// lui/addi with %hi(quiz_states) and %lo(quiz_states). The tables of the network
// come in through the pointer in a1 of quiz_net.
// Every routine below returns zeros, so every check fails until you replace it.

.globl quiz_rank
.type quiz_rank, @function
quiz_rank:                      # a0 = p * 1197 + o, p = a0, o = a1
    slli t0, a0, 6
    sub  t0, t0, a0

    slli t1, t0, 4
    slli a0, t0, 1
    add  t1, t1, a0
    add  t0, t1, t0
    add  a0, t0, a1
    ret
.size quiz_rank, .-quiz_rank



.globl quiz_slot
    .type quiz_slot, @function
quiz_slot:                      # a0 = quiz_states + 130 * i, i = a0
    slli    t0, a0, 7
    slli    t1, a0, 1
    add     t0, t0, t1
    la      t1, quiz_states
    add     a0, t1, t0
    ret
    .size quiz_slot, .-quiz_slot



.globl quiz_state_copy
    .type quiz_state_copy, @function
quiz_state_copy:                # element dst = element src, dst = a0, src = a1 (even)
    la      t2, quiz_states
    slli    t0, a0, 7
    slli    t1, a0, 1
    add     t0, t0, t1
    add     a0, t2, t0
    slli    t0, a1, 7
    slli    t1, a1, 1
    add     t0, t0, t1
    add     a1, t2, t0
    addi    t1, a1, 128
quiz_state_copy_loop:
    lw      t0, 0(a1)
    sw      t0, 0(a0)
    addi    a1, a1, 4
    addi    a0, a0, 4
    bne     a1, t1, quiz_state_copy_loop

    lhu     t0, 0(a1)
    sh      t0, 0(a0)
    ret
    .size quiz_state_copy, .-quiz_state_copy







.globl quiz_mul16
    .type quiz_mul16, @function
quiz_mul16:                     # a0 = a * b, a = a0, b = a1 from -4096 to 4096
    bgez    a1, quiz_mul16_pos
    neg     a0, a0
    neg     a1, a1
quiz_mul16_pos:
    mv      t0, a0
    li      a0, 0
    beqz    a1, quiz_mul16_end
quiz_mul16_loop:
    andi    t1, a1, 1
    srli    a1, a1, 1
    beqz    t1, quiz_mul16_skip
    add     a0, a0, t0
quiz_mul16_skip:
    slli    t0, t0, 1
    bnez    a1, quiz_mul16_loop
quiz_mul16_end:
    ret
    .size quiz_mul16, .-quiz_mul16






.globl quiz_net
    .type quiz_net, @function
quiz_net:                       # a0 = the sine of u in Q4.12, u = a0, tables at a1
    mv      a2, a0
    mv      a3, a1
    lh      a4, 48(a3)
    slli    a4, a4, 12
    li      a5, 0

quiz_net_loop:
    add     t0, a3, a5
    lh      t1, 0(t0)
    mv      t2, a2
    li      t3, 0
    beqz    t2, quiz_net_mul1_done
quiz_net_mul1:
    andi    t4, t2, 1
    srli    t2, t2, 1
    beqz    t4, quiz_net_mul1_skip
    add     t3, t3, t1
quiz_net_mul1_skip:
    slli    t1, t1, 1
    bnez    t2, quiz_net_mul1
quiz_net_mul1_done:
    srai    t3, t3, 12
    lh      t1, 16(t0)
    add     t1, t3, t1

    li      t2, 16384
    add     t1, t1, t2
    bgez    t1, quiz_net_clamp_hi
    li      t1, 0
quiz_net_clamp_hi:
    li      t2, 32767
    ble     t1, t2, quiz_net_interp
    mv      t1, t2

quiz_net_interp:
    srli    t2, t1, 10
    andi    t3, t1, 1023
    slli    t2, t2, 1
    add     t2, a3, t2
    lh      t4, 50(t2)
    lh      t5, 52(t2)
    sub     t5, t5, t4

    li      t6, 0
    beqz    t3, quiz_net_mul2_done
quiz_net_mul2:
    andi    a6, t3, 1
    srli    t3, t3, 1
    beqz    a6, quiz_net_mul2_skip
    add     t6, t6, t5
quiz_net_mul2_skip:
    slli    t5, t5, 1
    bnez    t3, quiz_net_mul2
quiz_net_mul2_done:
    srai    t6, t6, 10
    add     t4, t4, t6

    lh      t1, 32(t0)
    bgez    t4, quiz_net_mul3_init
    neg     t1, t1
    neg     t4, t4
quiz_net_mul3_init:
    li      t6, 0
    beqz    t4, quiz_net_mul3_done
quiz_net_mul3:
    andi    a6, t4, 1
    srli    t4, t4, 1
    beqz    a6, quiz_net_mul3_skip
    add     t6, t6, t1
quiz_net_mul3_skip:
    slli    t1, t1, 1
    bnez    t4, quiz_net_mul3
quiz_net_mul3_done:
    add     a4, a4, t6

    addi    a5, a5, 2
    li      t0, 16
    bne     a5, t0, quiz_net_loop

    srai    a0, a4, 12
    ret
    .size quiz_net, .-quiz_net


.globl quiz_dfs
    .type quiz_dfs, @function
quiz_dfs:                       # a0 = sum over m = n..0 of (x ^ m), n = a0, x = a1
    beqz    a0, quiz_dfs_base
    addi    sp, sp, -16
    sw      ra, 12(sp)
    sw      a0, 8(sp)
    addi    a0, a0, -1
    call    quiz_dfs
    lw      t0, 8(sp)
    lw      ra, 12(sp)
    addi    sp, sp, 16
    xor     t0, a1, t0
    add     a0, a0, t0
    ret
quiz_dfs_base:
    mv      a0, a1
    ret
    .size quiz_dfs, .-quiz_dfs
