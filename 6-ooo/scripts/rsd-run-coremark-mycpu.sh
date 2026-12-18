#!/usr/bin/env bash
# Build the MyCPU CoreMark sources (same core_portme.c / Lab libc+printf / flags / link order as
# scripts/build-coremark-mycpu.sh) for RSD and run on RSD Verilator (D-097).
# Usage: source scripts/ooo-env.sh && scripts/rsd-run-coremark-mycpu.sh [PAD ...]   (PAD in bytes, "" = none)
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck disable=SC1091
source "$ROOT/scripts/ooo-env.sh" >/dev/null

LAB3="${LAB3:-$ROOT/../ca2026-mycpu}"
TC="$RSD_ROOT/Processor/Src/Verification/TestCode"
SRC="$RSD_ROOT/Processor/Src"
CM_EXT="$TC/Coremark/External"
BOARD="$ROOT/bench/coremark-mycpu"
BOARD_RSD="$ROOT/bench/coremark-mycpu-rsd"
LAB_RT="$LAB3/software/runtime"
OUT_RAW="$ROOT/comparison/raw/rsd-coremark-mycpu-src"
BIN_TO_HEX="$RSD_ROOT/Processor/Tools/TestDriver/BinaryToHex.py"
BIN_SIZE=65536
ROM_PAD=4096
MAX_INSN="${MAX_INSN:-3000000}"
PADS=("$@"); [[ ${#PADS[@]} -eq 0 ]] && PADS=("")

CC=riscv64-unknown-elf-gcc
OBJCOPY=riscv64-unknown-elf-objcopy
OBJDUMP=riscv64-unknown-elf-objdump

CFLAGS=(
  -O3 -fno-builtin
  -fno-stack-protector -fno-zero-initialized-in-bss
  -ffreestanding -nostdlib -nostdinc -nostartfiles
  -mstrict-align
  -march=rv32im_zicsr_zifencei -mabi=ilp32
  -static -std=gnu11 -Wall
  -DMYCPU -DITERATIONS=1
  -I"$BOARD_RSD"
  -isystem "$LAB_RT/include"
  -I"$BOARD" -I"$CM_EXT" -I"$LAB_RT" -I"$TC"
)
LDFLAGS=(-static -nostdlib -nostartfiles -march=rv32im -mabi=ilp32 -T"$TC/rsd-ld.script" -L"$TC")

run_pad() {
  local pad="$1" name="coremark${1:+-pad$1}"
  local dir="$TC/MycpuCoremark" raw="$OUT_RAW/$name"
  mkdir -p "$dir" "$raw"
  sed '/^#error.*uart_send_char/c\    extern void platform_putchar(int); platform_putchar((unsigned char)c);' \
    "$CM_EXT/barebones/ee_printf.c" > "$dir/ee_printf.c"
  cat > "$dir/serial.c" <<'EOT'
#include "rsd-serial.h"
void serial_out_char(char val)
{
    while (!rsd_serial_try_write(val)) {
    }
}
EOT
  [[ -n "$pad" ]] && printf '\t.text\n\t.skip %s\n' "$pad" > "$dir/pad.S"
  local srcs=("$CM_EXT/core_list_join.c" "$CM_EXT/core_main.c" "$CM_EXT/core_matrix.c")
  [[ -n "$pad" ]] && srcs+=("$dir/pad.S")
  srcs+=("$CM_EXT/core_state.c" "$CM_EXT/core_util.c" "$BOARD/core_portme.c" "$dir/ee_printf.c"
         "$LAB_RT/libc.c" "$LAB_RT/printf.c" "$BOARD_RSD/port.c" "$dir/serial.c" "$TC/rsd-loader.c")
  local objs=() f base
  for f in "${srcs[@]}"; do
    base="$(basename "$f")"; base="${base%.*}"
    "$CC" "${CFLAGS[@]}" -c "$f" -o "$dir/$base.o" 2>/dev/null
    objs+=("$dir/$base.o")
  done
  "$CC" "${CFLAGS[@]}" -x assembler-with-cpp -c "$TC/rsd-crt.s" -o "$dir/rsd-crt.o"
  "$CC" "${LDFLAGS[@]}" -o "$dir/code.elf" "$dir/rsd-crt.o" "${objs[@]}" -lgcc >"$dir/link.log" 2>&1 \
    || { echo "LINK_FAIL $name"; tail -n 15 "$dir/link.log"; return 1; }
  "$OBJDUMP" -D "$dir/code.elf" >"$dir/code.dump"
  head -c "$ROM_PAD" /dev/zero >"$dir/dummy_rom.bin"
  "$OBJCOPY" -O binary --strip-all --strip-debug \
    --only-section .text* --only-section .rodata* --only-section .srodata* \
    --only-section .eh_frame* --only-section .bss* --only-section .data* \
    --only-section .sbss* --only-section .sdata* \
    --set-start=4096 --pad-to=65536 "$dir/code.elf" "$dir/code.rom.bin"
  cat "$dir/dummy_rom.bin" "$dir/code.rom.bin" >"$dir/code.bin"
  python3 "$BIN_TO_HEX" "$dir/code.bin" "$dir/code.hex" "$BIN_SIZE"
  cat >"$dir/cfg.xml" <<EOT
<?xml version='1.0' encoding='utf-8'?>
<Config>
  <MaxTestInstructions>${MAX_INSN}</MaxTestInstructions>
  <MaxNoCommitCycles>5000</MaxNoCommitCycles>
  <RegisterValues>
    <R10>0</R10>
    <PC>0x00001004</PC>
  </RegisterValues>
</Config>
EOT
  printf '2K performance run' >"$dir/serial.ref.txt"
  ( cd "$SRC"
    python3 ../Tools/TestDriver/RunTest.py --simulator=verilator -o \
      --max-test-instructions="$MAX_INSN" --serial-prefix \
      "Verification/TestCode/MycpuCoremark" >"$raw/run.log" 2>&1 ) || true
  cp -f "$dir/serial.out.txt" "$dir/verilator.log" "$dir/code.elf" "$raw/" 2>/dev/null || true
  python3 - "$name" "$raw" <<'PY'
import pathlib, re, sys
name, raw = sys.argv[1], pathlib.Path(sys.argv[2])
t = (raw / "serial.out.txt").read_text(errors="ignore") if (raw / "serial.out.txt").exists() else ""
c = re.search(r"perf: Cycles\s*:\s*(\d+)", t); i = re.search(r"perf: Instret\s*:\s*(\d+)", t)
ok = "Correct operation validated" in t
v = (raw / "verilator.log").read_text(errors="ignore") if (raw / "verilator.log").exists() else ""
def g(p):
    m = re.search(p + r":\s+(\d+)", v); return int(m.group(1)) if m else -1
brm, brd, com = g("Num of branch prediction misses"), g("Num of branch prediction misses detected on decode"), g("Num of committed RISC-V-ops")
if c and i:
    cy, ins = int(c.group(1)), int(i.group(1))
    row = f"| {name} | {cy} | {ins} | {ins/cy:.6f} | {'OK' if ok else 'FAIL'} | {brm} | {brd} | {com} |"
else:
    row = f"| {name} | — | — | — | no perf lines | | | |"
(raw / "row.md").write_text(row + "\n"); print(row)
PY
}

for p in "${PADS[@]}"; do run_pad "$p" || echo "| coremark${p:+-pad$p} | failed |"; done
