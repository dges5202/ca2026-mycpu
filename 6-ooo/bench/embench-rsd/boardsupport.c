/* RSD Embench board support: timed region via mcycle + minstret (D-043 style). */
#include "boardsupport.h"

static unsigned start_cycle, start_instret;
unsigned ca2026_measured_cycles;
unsigned ca2026_measured_instret;

/* picolibc `exit` → `_exit`; hang like rsd-crt `_end`. */
void _exit(int status)
{
  (void)status;
  for (;;)
    __asm__ volatile("nop");
}

void initialise_board(void) {}

void __attribute__((noinline)) start_trigger(void)
{
  __asm__ volatile("csrr %0, mcycle" : "=r"(start_cycle)::"memory");
  __asm__ volatile("csrr %0, minstret" : "=r"(start_instret)::"memory");
}

void __attribute__((noinline)) stop_trigger(void)
{
  unsigned end_cycle, end_instret;
  __asm__ volatile("csrr %0, mcycle" : "=r"(end_cycle)::"memory");
  __asm__ volatile("csrr %0, minstret" : "=r"(end_instret)::"memory");
  ca2026_measured_cycles = end_cycle - start_cycle;
  ca2026_measured_instret = end_instret - start_instret;
}
