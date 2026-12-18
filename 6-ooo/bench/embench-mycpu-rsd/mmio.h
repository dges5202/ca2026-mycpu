/* SPDX-License-Identifier: MIT
 * Minimal mmio.h for Lab MyCPU dhrystone.c on RSD (−DMYCPU).
 * RSD exposes 32-bit mcycle/minstret only (D-043); zero-extend to uint64_t.
 */
#pragma once

#include <stdint.h>

static inline uint64_t read_cycle(void)
{
    uint32_t v;
    __asm__ volatile("csrr %0, mcycle" : "=r"(v)::"memory");
    return v;
}

static inline uint64_t read_instret(void)
{
    uint32_t v;
    __asm__ volatile("csrr %0, minstret" : "=r"(v)::"memory");
    return v;
}

void bench_mark_start(void);
void bench_mark_stop(void);
