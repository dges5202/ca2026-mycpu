// SPDX-License-Identifier: MIT
// Q1 variant of irqtrap: same timer / wfi harness, but checksum does a hardware
// division every iteration so a timer interrupt can land on a division in
// progress (T3 Q1; Privileged interrupt at an instruction boundary).
//
// PERIOD is chosen by the student for the report; output lines other than
// perf: must stay deterministic for expected.txt.

#include <mmio.h>
#include <stdint.h>
#include <stdio.h>

#define ZICSR_ON ".option push\n.option arch, +zicsr\n"
#define ZICSR_OFF "\n.option pop"

#define PERIOD 800
#define TICKS 6
#define MCAUSE_MTI 0x80000007u
#define MIP_MTIP (1u << 7)
#define MSTATUS_MIE (1u << 3)

static volatile unsigned ticks;
static volatile unsigned limit;
static volatile unsigned in_work;
static volatile int computing;
static volatile uint32_t bad_cause;

static uint64_t mtime(void)
{
    uint32_t h, l, h2;

    do {
        h = mmio_read32(CLINT_BASE + CLINT_MTIME_HI);
        l = mmio_read32(CLINT_BASE + CLINT_MTIME_LO);
        h2 = mmio_read32(CLINT_BASE + CLINT_MTIME_HI);
    } while (h != h2);
    return ((uint64_t) h << 32) | l;
}

static void set_mtimecmp(uint64_t t)
{
    mmio_write32(CLINT_BASE + CLINT_MTIMECMP_LO, 0xffffffffu);
    mmio_write32(CLINT_BASE + CLINT_MTIMECMP_HI, (uint32_t) (t >> 32));
    mmio_write32(CLINT_BASE + CLINT_MTIMECMP_LO, (uint32_t) t);
}

__attribute__((used)) void timer_trap(void)
{
    uint32_t cause;

    __asm__ volatile(ZICSR_ON "csrr %0, mcause" ZICSR_OFF : "=r"(cause));
    if (cause != MCAUSE_MTI) {
        bad_cause = cause;
        mmio_write32(SIMCTRL_BASE + SIMCTRL_EXIT, 2);
        for (;;)
            ;
    }
    ticks++;
    if (computing)
        in_work++;

    set_mtimecmp(ticks < limit ? mtime() + PERIOD : ~0ull);
}

__attribute__((naked, aligned(4))) static void trap_vector(void)
{
    __asm__(
        "    addi    sp, sp, -64\n"
        "    sw      ra, 0(sp)\n    sw t0, 4(sp)\n    sw t1, 8(sp)\n"
        "    sw      t2, 12(sp)\n   sw a0, 16(sp)\n   sw a1, 20(sp)\n"
        "    sw      a2, 24(sp)\n   sw a3, 28(sp)\n   sw a4, 32(sp)\n"
        "    sw      a5, 36(sp)\n   sw a6, 40(sp)\n   sw a7, 44(sp)\n"
        "    sw      t3, 48(sp)\n   sw t4, 52(sp)\n   sw t5, 56(sp)\n"
        "    sw      t6, 60(sp)\n"
        "    call    timer_trap\n"
        "    lw      ra, 0(sp)\n    lw t0, 4(sp)\n    lw t1, 8(sp)\n"
        "    lw      t2, 12(sp)\n   lw a0, 16(sp)\n   lw a1, 20(sp)\n"
        "    lw      a2, 24(sp)\n   lw a3, 28(sp)\n   lw a4, 32(sp)\n"
        "    lw      a5, 36(sp)\n   lw a6, 40(sp)\n   lw a7, 44(sp)\n"
        "    lw      t3, 48(sp)\n   lw t4, 52(sp)\n   lw t5, 56(sp)\n"
        "    lw      t6, 60(sp)\n"
        "    addi    sp, sp, 64\n"
        "    mret\n");
}

// Same LCG mix as irqtrap, plus a real DIVU each iteration (volatile divisor
// so -O2 cannot turn it into a multiply; T3 Q1 needs a divider stall).
static uint32_t checksum(int n)
{
    uint32_t x = 12345, sum = 0;
    volatile uint32_t divisor = 17u;

    for (int i = 0; i < n; i++) {
        x = x * 1103515245u + 12345u;
        sum = (sum << 5 | sum >> 27) ^ (x >> 9);
        sum ^= (x / divisor);
    }
    return sum;
}

int main(void)
{
    uint32_t mie, mip;

    __asm__ volatile(ZICSR_ON "csrw mtvec, %0" ZICSR_OFF : : "r"(trap_vector));
    limit = TICKS;
    set_mtimecmp(mtime() + PERIOD);
    __asm__ volatile(ZICSR_ON "csrw mie, %0" ZICSR_OFF : : "r"(MIP_MTIP));
    __asm__ volatile(ZICSR_ON "csrs mstatus, %0" ZICSR_OFF
                     :
                     : "r"(MSTATUS_MIE));

    computing = 1;
    uint32_t sum = checksum(3000);
    computing = 0;
    printf("checksum: %08x\n", (unsigned) sum);

    while (ticks < TICKS)
        ;
    printf("ticks: %u\n", ticks);

    unsigned sleeps = 0;
    __asm__ volatile(ZICSR_ON "csrc mstatus, %0" ZICSR_OFF
                     :
                     : "r"(MSTATUS_MIE));
    limit = TICKS + 2;
    set_mtimecmp(mtime() + PERIOD);
    while (ticks < limit) {
        __asm__ volatile("wfi");
        __asm__ volatile(ZICSR_ON
                         "csrs mstatus, %0\n\tcsrc mstatus, %0" ZICSR_OFF
                         :
                         : "r"(MSTATUS_MIE));
        sleeps++;
    }
    printf("wfi: %u more ticks, woken %s\n", ticks - TICKS,
           sleeps >= 2 ? "at least twice" : "too rarely");

    __asm__ volatile(ZICSR_ON "csrc mstatus, %0" ZICSR_OFF
                     :
                     : "r"(MSTATUS_MIE));
    __asm__ volatile(ZICSR_ON "csrc mie, %0" ZICSR_OFF : : "r"(MIP_MTIP));
    __asm__ volatile(ZICSR_ON "csrr %0, mie" ZICSR_OFF : "=r"(mie));

    set_mtimecmp(mtime());
    do {
        __asm__ volatile(ZICSR_ON "csrr %0, mip" ZICSR_OFF : "=r"(mip));
    } while (!(mip & MIP_MTIP));
    printf("mie: %08x, mip.MTIP: %u, bad causes: %u\n", (unsigned) mie,
           (unsigned) ((mip & MIP_MTIP) != 0), (unsigned) bad_cause);
    printf("perf: %u of %u ticks landed in the checksum\n", in_work, ticks);
    return ticks == TICKS + 2 ? 0 : 1;
}
