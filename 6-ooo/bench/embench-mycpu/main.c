/* SPDX-License-Identifier: MIT
 * Embench main for MyCPU: timed fair IPC + verify (CA2026 M6).
 */
#include "support.h"
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>

extern uint64_t ca2026_measured_cycles;
extern uint64_t ca2026_measured_instret;

int main(void)
{
  volatile int result;
  int correct;

  initialise_board();
  initialise_benchmark();
  warm_caches(WARMUP_HEAT);

  start_trigger();
  result = benchmark();
  stop_trigger();

  correct = verify_benchmark(result);

  printf("perf: Cycles          : %llu\n", (unsigned long long)ca2026_measured_cycles);
  printf("perf: Instret         : %llu\n", (unsigned long long)ca2026_measured_instret);
  if (correct)
    printf("Embench verify: OK\n");
  else
    printf("Embench verify: FAIL\n");

  exit(correct ? 0 : 1);
  return 0;
}
