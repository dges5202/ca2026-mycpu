/* SPDX-License-Identifier: MIT */
/* Lab MyCPU's link.ld with the Embench code at RSD's addresses modulo 64 KiB (D-100).
 *
 * RSD (scripts/rsd-run-embench-mycpu.sh, rsd-ld.script) links rsd-crt.o (ends at 0x162c), then the bench objects,
 * main.o, boardsupport.o, beebsc.o, libc.o, printf.o, its own port.o, serial.o and rsd-loader.o, then libgcc.
 * Two pieces differ in size between the cores: boardsupport.o (RSD 232 bytes with its strchr; MyCPU reads 64-bit counters,
 * D-043) and the runtime between printf.o and libgcc (RSD 496 bytes; MyCPU has uart.o there and the platform back
 * end in its slot). Both are left as holes of RSD's size, and MyCPU's own boardsupport.o and uart.o go after
 * libgcc, so the bench code, beebsc, libc, printf and libgcc are at RSD's addresses. Data is not matched (RSD
 * keeps .data in its RAM at 0x80000000).
 */

OUTPUT_ARCH("riscv")
ENTRY(_start)

MEMORY
{
    RAM (rwx) : ORIGIN = 0x80000000, LENGTH = 4M
}

SECTIONS
{
    .text : {
        KEEP(*(.text.start))
        . = 0x162c;
        EXCLUDE_FILE(*platform_*.o *boardsupport.o *beebsc.o *libc.o *printf.o *uart.o *libgcc.a:*) *(.text)
        . += 232;
        *beebsc.o(.text)
        *libc.o(.text)
        *printf.o(.text)
        . += 496;
        *libgcc.a:*(.text)
        *boardsupport.o(.text)
        *uart.o(.text)
        EXCLUDE_FILE(*platform_*.o) *(.text.*)
        . = ALIGN(4);
        __platform_start = .;
        *platform_*.o(.text.platform_putchar)
        . = __platform_start + 64;
        *platform_*.o(.text.platform_exit)
        . = __platform_start + 128;
        *platform_*.o(.text.bench_mark_start)
        . = __platform_start + 192;
        *platform_*.o(.text.bench_mark_stop)
        . = __platform_start + 256;
        *platform_*.o(.text.platform_init)
        . = __platform_start + 320;
        *platform_*.o(.text .text.* .rodata .rodata.* .srodata .srodata.*)
        *platform_*.o(.data .data.* .sdata .sdata.*)
        *platform_*.o(.sbss .sbss.* .bss .bss.* COMMON)
        __platform_end = .;
        . = __platform_start + 1024;
    } > RAM
    ASSERT(__platform_end <= __platform_start + 1024,
           "the platform back end does not fit in its slot")

    .rodata : ALIGN(4) {
        *(.rodata .rodata.*)
        *(.srodata .srodata.*)
    } > RAM

    .data : ALIGN(4) {
        *(.data .data.*)
    } > RAM

    .sdata : ALIGN(4) {
        __global_pointer$ = . + 0x800;
        *(.sdata .sdata.*)
    } > RAM

    .bss (NOLOAD) : ALIGN(4) {
        __bss_start = .;
        *(.sbss .sbss.*)
        *(.scommon)
        *(.bss .bss.*)
        *(COMMON)
        . = ALIGN(4);
        __bss_end = .;
    } > RAM

    . = ALIGN(16);
    _end = .;

    __stack_top = ORIGIN(RAM) + LENGTH(RAM);
    ASSERT(__stack_top % 16 == 0, "the ABI needs a 16-byte aligned stack")
    __heap_end = __stack_top - 64K; /* 64 KiB of stack */
    ASSERT(_end <= __heap_end, "program does not fit in RAM below the stack")

    /DISCARD/ : {
        *(.comment)
        *(.note .note.*)
        *(.eh_frame .eh_frame.*)
    }
}
