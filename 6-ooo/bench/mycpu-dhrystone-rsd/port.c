/* SPDX-License-Identifier: MIT
 * Host glue so Lab MyCPU dhrystone.c (−DMYCPU) runs on RSD Verilator.
 * Uses Lab runtime/printf.c via platform_putchar (syscalls.h).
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

void exit(int code) __attribute__((noreturn));
void exit(int code) { platform_exit(code); }

void bench_mark_start(void) {}
void bench_mark_stop(void) {}

enum { HEAP_BYTES = 8192 };
static unsigned char heap[HEAP_BYTES];
static size_t heap_used;

void *malloc(size_t n)
{
    size_t align = (heap_used + 7u) & ~7u;
    if (align + n > HEAP_BYTES)
        return NULL;
    void *p = &heap[align];
    heap_used = align + n;
    return p;
}

void free(void *p) { (void)p; }

char *strcpy(char *dst, const char *src)
{
    char *d = dst;
    while ((*d++ = *src++))
        ;
    return dst;
}

int strcmp(const char *a, const char *b)
{
    while (*a && *a == *b) {
        a++;
        b++;
    }
    return (unsigned char)*a - (unsigned char)*b;
}
