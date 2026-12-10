# SPDX-License-Identifier: MIT
# Minimal riscv-tests environment for spike (M-mode, no paging).
# Owned by this project (not generated). Used by scripts/run-riscv-tests-spike.sh.
#
# Flow: _env_start sets mtvec, then jumps to the test's _start.
# The test ends with `ecall` with a0 = 0 (pass) or a0 = (n << 1) | 1 (fail).
# trap_handler writes a0 to `tohost`; spike exits with code tohost >> 1,
# so exit 0 = pass and exit n = failing test number.

    .option norelax
    .section .text.init, "ax", @progbits
    .globl _env_start
_env_start:
    # Clear x1..x31 so the test starts from the same register state on every platform:
    # spike's boot ROM and the RSD reset stub leave different values behind (D-065).
    # x5 first: the RSD reset stub uses t0 for its jump, so t0 is the first residue to clear.
    li   t0, 0
    .irp i,1,2,3,4,6,7,8,9,10,11,12,13,14,15,16,17,18,19,20,21,22,23,24,25,26,27,28,29,30,31
    li   x\i, 0
    .endr
    la   t0, trap_handler
    csrw mtvec, t0
    j    _start

    .align 2
trap_handler:
    la   t1, tohost
    bnez a0, 2f
    li   a0, 1                  # pass: tohost = 1 -> spike exit 0
2:  sw   a0, 0(t1)
#ifdef RSD_END
    # RSD ends a run when the committed PC's low 16 bits equal 0x1004 (PC_GOAL):
    # the RSD build links .rsd_end at 0x80001004 (scripts/rsd_cosim.py).
    j    _rsd_end
#else
1:  j    1b
#endif

#ifdef RSD_END
    .section .rsd_end, "ax", @progbits
    .globl _rsd_end
_rsd_end:
    j    _rsd_end
    .text
#endif

    .section .tohost, "aw", @progbits
    .align 6
    .globl tohost
tohost:
    .word 0
    .align 6
    .globl fromhost
fromhost:
    .word 0
