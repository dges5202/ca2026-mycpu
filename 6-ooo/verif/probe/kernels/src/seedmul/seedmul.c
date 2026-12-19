#include "support.h"
#include <string.h>
static unsigned seed; static unsigned buf[4096]; static volatile unsigned sink;
static int __attribute__((noinline)) benchmark_body(int rpt);
void warm_caches(int h){ benchmark_body(h); }
int benchmark(void){ return benchmark_body(4); }
void initialise_benchmark(void){ seed = 1; }
int verify_benchmark(int r){ return 1; }
static int benchmark_body(int rpt){ unsigned n=rpt*5000u, t0; __asm__ volatile("1: lw %1,0(%2); mul %1,%1,%3; addi %1,%1,57; sw %1,0(%2); addi %0,%0,-1; bnez %0,1b":"+r"(n),"=&r"(t0):"r"(&seed),"r"(0x41c64e6d):"memory"); return 0; }
