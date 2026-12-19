#!/usr/bin/env bash
# Build Embench integer benches for MyCPU link.ld → build/bench-sw/.../embench-<name>.elf
# Usage: scripts/build-embench-mycpu.sh [bench ...]
# LDSCRIPT: linker script (default Lab link.ld; bench/embench-mycpu/link-rsdlayout.ld = RSD's code addresses mod 64 KiB, D-100)
# OUT: output directory
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
LAB3="${LAB3:-$ROOT/../ca2026-mycpu}"
EMB="${EMB:-$ROOT/third_party/embench-iot}"
BOARD="$ROOT/bench/embench-mycpu"
LAB_RT="$LAB3/software/runtime"
OUT="${OUT:-$ROOT/build/bench-sw/sw/mycpu/rv32im_zicsr}"

DEFAULT_BENCHES=(aha-mont64 crc32 edn huffbench matmult-int nettle-aes nettle-sha256 nsichneu picojpeg qrduino sglib-combined slre statemate ud wikisort)
BENCHES=("${@:-${DEFAULT_BENCHES[@]}}")

test -d "$EMB/src" || { echo "missing $EMB (scripts/fetch-embench.sh)"; exit 1; }

CC=riscv64-unknown-elf-gcc
OBJDUMP=riscv64-unknown-elf-objdump

CFLAGS=(
  -O3 -fno-builtin
  -fno-stack-protector -fno-zero-initialized-in-bss
  -ffreestanding -nostdlib -nostdinc -nostartfiles
  -mstrict-align
  -march=rv32im_zicsr_zifencei -mabi=ilp32
  -static -std=gnu11 -Wall
  -DMYCPU -DCPU_MHZ=1 -DWARMUP_HEAT=1
  -DHAVE_BOARDSUPPORT_H
  -isystem "$LAB_RT/include"
  -I"$BOARD" -I"$BOARD/include"
  -I"$EMB/support"
  -I"$EMB/config/riscv32/chips/generic"
  -I"$LAB_RT"
)

RT_SRCS=(
  "$LAB_RT/crt0.S"
  "$LAB_RT/libc.c"
  "$LAB_RT/printf.c"
  "$LAB_RT/uart.c"
  "$LAB_RT/platform_mycpu.c"
)

mkdir -p "$OUT"

build_one() {
  local b="$1"
  local obj="$OUT/obj/embench-$b"
  mkdir -p "$obj"
  local objs=() f base o

  for f in "$EMB/src/$b"/*.c \
           "$BOARD/main.c" \
           "$BOARD/boardsupport.c" \
           "$EMB/support/beebsc.c" \
           "${RT_SRCS[@]}"; do
    base=$(basename "$f")
    base=${base%.*}
    o="$obj/$base.o"
    if [[ "$f" == *.S ]]; then
      "$CC" "${CFLAGS[@]}" -c "$f" -o "$o"
    else
      "$CC" "${CFLAGS[@]}" -c "$f" -o "$o"
    fi
    objs+=("$o")
  done

  "$CC" -march=rv32im_zicsr_zifencei -mabi=ilp32 -nostdlib -static \
    -T "${LDSCRIPT:-$LAB_RT/link.ld}" -Wl,--no-warn-rwx-segments -Wl,--no-relax-gp \
    -Wl,-Map="$OUT/embench-$b.map" \
    -o "$OUT/embench-$b.elf" "${objs[@]}" -lgcc

  "$OBJDUMP" -d "$OUT/embench-$b.elf" > "$OUT/embench-$b.dis"
  echo "Built $OUT/embench-$b.elf"
}

for b in "${BENCHES[@]}"; do
  echo "=== $b ==="
  build_one "$b"
done
