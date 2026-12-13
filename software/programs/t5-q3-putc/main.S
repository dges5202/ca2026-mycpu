# SPDX-License-Identifier: MIT
# T5 Q3: timed stores to RAM vs SimCtrl PUTC (0x10001004).
# Loop body matches the prediction: sw ; addi ; bnez (one store per iteration).

    .equ N, 128
    .equ PUTC, 0x10001004

    .text
    .globl main
    .type main, @function
main:
    addi sp, sp, -32
    sw   ra, 28(sp)
    sw   s0, 24(sp)
    sw   s1, 20(sp)

    # --- RAM store loop ---
    li   t0, N
    la   t1, buf
    csrr t2, mcycle
1:
    sw   t0, 0(t1)
    addi t0, t0, -1
    bnez t0, 1b
    csrr t3, mcycle
    sub  s0, t3, t2

    # --- PUTC store loop (emits N dots on the console) ---
    li   t0, N
    li   t1, PUTC
    li   t4, 46
    csrr t2, mcycle
2:
    sw   t4, 0(t1)
    addi t0, t0, -1
    bnez t0, 2b
    csrr t3, mcycle
    sub  s1, t3, t2

    la   a0, msg_ram
    mv   a1, s0
    srli a2, s0, 7
    call printf
    la   a0, msg_putc
    mv   a1, s1
    srli a2, s1, 7
    call printf

    lw   ra, 28(sp)
    lw   s0, 24(sp)
    lw   s1, 20(sp)
    li   a0, 0
    addi sp, sp, 32
    ret

    .data
    .align 2
buf:
    .word 0
msg_ram:
    .asciz "\nperf: ram total=%u per=%u\n"
msg_putc:
    .asciz "perf: putc total=%u per=%u\n"
