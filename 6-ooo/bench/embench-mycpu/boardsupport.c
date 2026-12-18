/* SPDX-License-Identifier: MIT
 * Embench board support for Lab MyCPU / OoO CoreSystem (CSR fair IPC).
 */
#include "boardsupport.h"
#include <mmio.h>

static uint64_t start_cycle, start_instret;
uint64_t ca2026_measured_cycles;
uint64_t ca2026_measured_instret;

void initialise_board(void) {}

void __attribute__((noinline)) start_trigger(void)
{
  bench_mark_start();
  start_cycle = read_cycle();
  start_instret = read_instret();
}

void __attribute__((noinline)) stop_trigger(void)
{
  uint64_t end_cycle = read_cycle();
  uint64_t end_instret = read_instret();
  bench_mark_stop();
  ca2026_measured_cycles = end_cycle - start_cycle;
  ca2026_measured_instret = end_instret - start_instret;
}

/* slre needs strchr; the Lab runtime libc lacks it. */
char *strchr(const char *s, int c)
{
  for (;; s++) {
    if (*s == (char)c) return (char *)s;
    if (*s == 0) return 0;
  }
}
