# SPDX-License-Identifier: MIT
# Latency probe, run unchanged on RSD and MyCPU (scripts/latency_probe.py).
#
# Each kernel has two labels, m_<name>_a and m_<name>_b. The result is the distance in commit cycles
# between the last commits of the two; for a chain, the median distance of one step. The program makes 4 passes: the first three fill RSD's caches
# (MyCPU has ideal ones), and only the last one is measured (s1 = 1). Branches that shall mispredict
# are not taken in the first three passes, so they have no BTB entry.
# GATE makes t0 = 0 through two dependent divides. A kernel whose first operand needs t0 starts when
# everything older has finished, so older work does not hold back its commits. Its argument is a result
# of the kernel before, so that its divides do not take the divider from that kernel.
# A core may hold back the commit of a mispredicted branch until recovery is over (RSD does), so those
# kernels start at the instruction that produces the branch's operand.
# The code must stay below 4 KiB, so that no two branches share a BTB entry.

    .option norelax
    .macro NOPS n
    .rept \n
    nop
    .endr
    .endm
    .equ DIVR, 0x8000               # 0x40000000 / 0x8000 = 0x8000: a divide that can feed itself
    .macro GATE prev
    NOPS 16
    sub  a3, \prev, \prev
    li   a1, DIVR
    add  a1, a1, a3
    li   a2, 0x40000000
    divu t0, a2, a1
    divu t0, a2, t0
    sub  t0, t0, a1
    .endm

    .text
    .globl _start, probe_done
_start:
    la   s2, cell                   # cell holds its own address
    sw   s2, 0(s2)
    li   s0, 4
    li   s1, 0
pass:

# ---- chains: n dependent instructions ----
    GATE s2
    mv   t1, t0
    .balign 8
m_alu_a:  addi t1, t1, 1
    .rept 14
    addi t1, t1, 1
    .endr
m_alu_b:  addi t1, t1, 1

    GATE t1
    add  t1, s2, t0
    .balign 8
m_load_a: lw t1, 0(t1)
    .rept 14
    lw   t1, 0(t1)
    .endr
m_load_b: lw t1, 0(t1)

    GATE t1
    add  t1, s2, t0
    .balign 8
m_loadalu_a: lw t1, 0(t1)
    addi t1, t1, 0
    .rept 6
    lw   t1, 0(t1)
    addi t1, t1, 0
    .endr
m_loadalu_b: lw t1, 0(t1)

    GATE t1
    addi t1, t0, 3
    .balign 8
m_mul_a:  mul t1, t1, t1
    .rept 6
    mul  t1, t1, t1
    .endr
m_mul_b:  mul t1, t1, t1

    GATE t1                            # quotient of 1 bit
    li   t2, 1
    addi t1, t0, 1
    .balign 8
m_div1_a: divu t1, t2, t1
    .rept 2
    divu t1, t2, t1
    .endr
m_div1_b: divu t1, t2, t1

    GATE t1                            # quotient of 16 bits
    li   t2, 0x40000000
    add  t1, t0, a1
    .balign 8
m_div16_a: divu t1, t2, t1
    .rept 2
    divu t1, t2, t1
    .endr
m_div16_b: divu t1, t2, t1

# ---- 32 independent ALU ops, waiting in the window ----
    GATE t1
    .balign 8
m_par_a:  addi t1, t0, 1
    addi t2, t0, 2
    .rept 7
    addi t3, t0, 3
    addi t4, t0, 4
    addi t5, t0, 5
    addi t6, t0, 6
    .endr
    addi t1, t0, 1
m_par_b:  addi t2, t0, 2

# ---- mispredicted branch in an empty pipeline (the first branch empties it) ----
    GATE t2
    add  t1, t0, s1
    bnez t1, 1f
    NOPS 79
    .balign 8
1:
m_misp_a: add t1, t1, x0
    bnez t1, 2f
    NOPS 79
    .balign 8
2:
m_misp_b: nop

# ---- mispredicted branch that waited for a divide: the wrong path fills the window ----
    GATE t1
    .balign 8
m_mispfull_a: add t1, t0, s1
    bnez t1, 1f
    NOPS 79
    .balign 8
1:
m_mispfull_b: nop

# ---- jal without a BTB entry: its line is warm, but only slot 0 ran before ----
    GATE t1
    la   t5, 1f
    slli t6, s1, 2
    add  t5, t5, t6
    add  t5, t5, t0
    jr   t5                         # last pass: mispredicts, so the pipeline is empty
    .balign 8
1:  j    2f
m_jal_a:  j 2f
    NOPS 8
    .balign 8
2:
m_jal_b:  nop

# ---- ordering violation: a load runs ahead of a store to the same address (last pass only) ----
    GATE t5
    addi t4, s2, 64
    slli t5, s1, 6
    sub  t4, t4, t5                 # last pass: cell; before: cell + 64
    .balign 8
m_viol_a: add t4, t4, t0
    sw   s2, 0(t4)
m_viol_b: lw t5, 0(s2)
    addi t5, t5, 0
    NOPS 64                         # as many younger instructions on both: RSD stops rename at the csrr below

# ---- a CSR read between two ALU ops ----
    GATE t5
    .balign 8
m_csr_a:  addi t1, t0, 1
    csrr t2, mscratch
m_csr_b:  addi t3, x0, 1

# ---- I$ misses: straight-line code that only the last pass runs (it is not after any branch, so no
# wrong path fetches it before); one step = one 8-byte line ----
    GATE t3
    la   t5, icm_back
    la   t6, icm_code
    sub  t6, t6, t5
    neg  a4, s1                     # -1 in the last pass, 0 before
    and  t6, t6, a4
    add  t5, t5, t6
    add  t5, t5, t0
    jr   t5
icm_back:

# ---- D$ misses: a chain of loads through lines that only the last pass reads ----
    GATE t5
    la   t1, dcm_line0
    sub  t1, t1, s2
    neg  a4, s1
    and  t1, t1, a4
    add  t1, t1, s2                 # last pass: dcm_line0; before: cell
    add  t1, t1, t0
    .balign 8
m_dcmiss_a: lw t1, 0(t1)
    .rept 6
    lw   t1, 0(t1)
    .endr
m_dcmiss_b: lw t1, 0(t1)
    mv   t3, t1

    addi s0, s0, -1
    addi t0, s0, -1
    seqz s1, t0
    beqz s0, probe_done
    j    pass

    .balign 8
probe_done:
    li   a0, 0
    ecall

    .balign 8
icm_code:
m_icmiss_a: nop
    nop
    .rept 6
    nop
    nop
    .endr
m_icmiss_b: nop
    nop
    j    icm_back

    .data
    .balign 64
cell:
    .word 0
    .fill 31, 4, 0
# eight lines in different sets, each holding the address of the next (the last one points to itself)
    .balign 64
dcm_line0: .word dcm_line1
    .balign 64
dcm_line1: .word dcm_line2
    .balign 64
dcm_line2: .word dcm_line3
    .balign 64
dcm_line3: .word dcm_line4
    .balign 64
dcm_line4: .word dcm_line5
    .balign 64
dcm_line5: .word dcm_line6
    .balign 64
dcm_line6: .word dcm_line7
    .balign 64
dcm_line7: .word dcm_line7
    .fill 15, 4, 0
