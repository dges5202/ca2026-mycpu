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
    la   t0, trap_handler
    csrw mtvec, t0
    j    _start

    .align 2
trap_handler:
    la   t1, tohost
    bnez a0, 2f
    li   a0, 1                  # pass: tohost = 1 -> spike exit 0
2:  sw   a0, 0(t1)
1:  j    1b

    .section .tohost, "aw", @progbits
    .align 6
    .globl tohost
tohost:
    .word 0
    .align 6
    .globl fromhost
fromhost:
    .word 0
