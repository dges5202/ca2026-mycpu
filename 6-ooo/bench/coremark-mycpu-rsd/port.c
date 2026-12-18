/* SPDX-License-Identifier: MIT
 * Host glue so the MyCPU Embench build (bench/embench-mycpu: main.c, boardsupport.c, Lab libc.c/printf.c)
 * runs on RSD Verilator: the same sources and flags as MyCPU, only the platform differs (D-097).
 */
#include <stddef.h>
#include <stdint.h>

#include "syscalls.h"

void serial_out_char(char val);

void platform_init(void) {}

void platform_putchar(int c) { serial_out_char((char)c); }

/* rsd-crt.s: PC_GOAL is _end (0x1004). Hang there so RunTest completes. */
extern void _end(void);

void platform_exit(int code)
{
    (void)code;
    __asm__ volatile("fence iorw, iorw");
    _end();
    __builtin_unreachable();
}

/* Lab libc.c: exit() calls platform_exit(); its malloc (unused by Embench, which has malloc_beebs) wants a heap end. */
char __heap_end[1];

void bench_mark_start(void) {}
void bench_mark_stop(void) {}
