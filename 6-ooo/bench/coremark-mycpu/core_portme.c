/* MyCPU OoO CoreMark portme: timed region via CSR (fair IPC). */
#include "coremark.h"
#include <mmio.h>
#include "syscalls.h"

volatile ee_s32 seed1_volatile = 0;
volatile ee_s32 seed2_volatile = 0;
volatile ee_s32 seed3_volatile = 0x66;
volatile ee_s32 seed4_volatile = ITERATIONS;
volatile ee_s32 seed5_volatile = 0;
ee_u32 default_num_contexts = 1;

static uint64_t start_cycle, measured_cycles;
static uint64_t start_instret, measured_instret;

void start_time(void)
{
    bench_mark_start();
    start_cycle = read_cycle();
    start_instret = read_instret();
}

void stop_time(void)
{
    uint64_t end_cycle = read_cycle();
    uint64_t end_instret = read_instret();
    bench_mark_stop();
    measured_cycles = end_cycle - start_cycle;
    measured_instret = end_instret - start_instret;
}

CORE_TICKS get_time(void) { return 10; }
secs_ret time_in_secs(CORE_TICKS ticks) { return ticks; }

void portable_init(core_portable *p, int *argc, char *argv[])
{
    (void)argc;
    (void)argv;
    if (sizeof(ee_ptr_int) != sizeof(void *) || sizeof(ee_u32) != 4) {
        ee_printf("ERROR! Invalid CoreMark data types.\n");
    }
    p->portable_id = 1;
}

void portable_fini(core_portable *p)
{
    p->portable_id = 0;
    /* ee_printf is integer-only (no %llu); match RSD hex style for the harness parser. */
    ee_printf("perf: Cycles          : %u\n", (ee_u32)measured_cycles);
    ee_printf("perf: Instret         : %u\n", (ee_u32)measured_instret);
}
