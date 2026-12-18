#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# Build Lab MyCPU Dhrystone / DureMark with the comparison GCC freeze into build/bench-sw/.
# --no-relax-gp (D-097): Lab link.ld defines gp, RSD's does not; gp relaxation would drop instructions only on MyCPU.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
LAB3="${LAB3:-$ROOT/../ca2026-mycpu}"
OUT="${OUT:-$ROOT/build/bench-sw}"
LOOPS="${LOOPS:-2000}"
ITERATIONS="${ITERATIONS:-20}"

make -C "$LAB3/software" PLATFORM=mycpu ARCH=rv32im_zicsr \
  LOOPS="$LOOPS" ITERATIONS="$ITERATIONS" dhrystone duremark \
  RISCV=/usr CROSS=riscv64-unknown-elf- BUILD="$OUT" \
  LDFLAGS="-march=rv32im_zicsr -mabi=ilp32 -nostdlib -static -T runtime/link.ld -Wl,--no-warn-rwx-segments -Wl,--no-relax-gp"

echo "ELFs under $OUT/sw/mycpu/rv32im_zicsr/"
ls -l "$OUT/sw/mycpu/rv32im_zicsr/"*.elf
