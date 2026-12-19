#include "support.h"
#include <string.h>
static unsigned seed; static unsigned buf[4096]; static volatile unsigned sink;
static int __attribute__((noinline)) benchmark_body(int rpt);
void warm_caches(int h){ benchmark_body(h); }
int benchmark(void){ return benchmark_body(4); }
void initialise_benchmark(void){ seed = 1; }
int verify_benchmark(int r){ return 1; }
static int benchmark_body(int rpt){ unsigned s=0; for(int r=0;r<rpt*2;r++){ unsigned*p=buf,*e=buf+4096; __asm__ volatile("1: lw t0,0(%0); lw t1,16(%0); lw t2,32(%0); lw t3,48(%0); addi %0,%0,64; add %1,%1,t0; add %1,%1,t1; add %1,%1,t2; add %1,%1,t3; bne %0,%2,1b":"+r"(p),"+r"(s):"r"(e):"t0","t1","t2","t3"); } sink=s; return 0; }
