#!/usr/bin/env bash
# Build official CoreMark (RSD External rev) for MyCPU link.ld → build/bench-sw/.../coremark.elf
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
LAB3="${LAB3:-$ROOT/../ca2026-mycpu}"
ITERATIONS="${ITERATIONS:-1}"
# PAD (bytes, D-097 layout A/B): a zero-filled .text object between core_matrix.o and core_state.o; output coremark-pad<PAD>.elf
PAD="${PAD:-}"
NAME="${NAME:-coremark${PAD:+-pad$PAD}}"
# LDSCRIPT: linker script (default Lab link.ld; bench/coremark-mycpu/link-rsdlayout.ld = RSD addresses mod 64 KiB)
CM_EXT="${COREMARK_EXTERNAL:-$ROOT/third_party/rsd/Processor/Src/Verification/TestCode/Coremark/External}"
BOARD="$ROOT/bench/coremark-mycpu"
OUT="$ROOT/build/bench-sw/sw/mycpu/rv32im_zicsr"
OBJ="$OUT/obj/coremark"
LAB_RT="$LAB3/software/runtime"

test -f "$CM_EXT/core_main.c" || { echo "missing CoreMark External at $CM_EXT"; exit 1; }
mkdir -p "$OBJ"

CC=riscv64-unknown-elf-gcc
OBJDUMP=riscv64-unknown-elf-objdump

# Adapt barebones ee_printf UART stub → Lab platform_putchar
sed '/^#error.*uart_send_char/c\    extern void platform_putchar(int); platform_putchar((unsigned char)c);' \
  "$CM_EXT/barebones/ee_printf.c" > "$OBJ/ee_printf.c"

# Match RSD Verification/TestCode Makefile.inc: -O3 -fno-builtin (fair same-source).
CFLAGS=(
  -O3 -fno-builtin
  -fno-stack-protector -fno-zero-initialized-in-bss
  -ffreestanding -nostdlib -nostdinc -nostartfiles
  -mstrict-align
  -march=rv32im_zicsr_zifencei -mabi=ilp32
  -static -std=gnu11 -Wall
  -DMYCPU -DITERATIONS="$ITERATIONS"
  -isystem "$LAB_RT/include"
  -I"$BOARD"
  -I"$CM_EXT"
  -I"$LAB_RT"
)

SRCS=(
  "$CM_EXT/core_list_join.c"
  "$CM_EXT/core_main.c"
  "$CM_EXT/core_matrix.c"
  ${PAD:+"$OBJ/pad_$PAD.S"}
  "$CM_EXT/core_state.c"
  "$CM_EXT/core_util.c"
  "$BOARD/core_portme.c"
  "$OBJ/ee_printf.c"
  "$LAB_RT/crt0.S"
  "$LAB_RT/libc.c"
  "$LAB_RT/printf.c"
  "$LAB_RT/uart.c"
  "$LAB_RT/platform_mycpu.c"
)

objs=()
if [[ -n "$PAD" ]]; then printf '\t.text\n\t.skip %s\n' "$PAD" > "$OBJ/pad_$PAD.S"; fi
for f in "${SRCS[@]}"; do
  base=$(basename "$f")
  base=${base%.*}
  o="$OBJ/$base.o"
  if [[ "$f" == *.S ]]; then
    "$CC" "${CFLAGS[@]}" -c "$f" -o "$o"
  else
    "$CC" "${CFLAGS[@]}" -c "$f" -o "$o"
  fi
  objs+=("$o")
done

"$CC" -march=rv32im_zicsr -mabi=ilp32 -nostdlib -static \
  -T "${LDSCRIPT:-$LAB_RT/link.ld}" -Wl,--no-warn-rwx-segments -Wl,--no-relax-gp \
  -Wl,-Map="$OUT/$NAME.map" \
  -o "$OUT/$NAME.elf" "${objs[@]}" -lgcc

"$OBJDUMP" -d "$OUT/$NAME.elf" > "$OUT/$NAME.dis"
echo "Built $OUT/$NAME.elf (ITERATIONS=$ITERATIONS)"
