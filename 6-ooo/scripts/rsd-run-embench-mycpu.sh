#!/usr/bin/env bash
# Build the MyCPU Embench sources (same main.c / boardsupport.c / Lab libc+printf / flags as
# scripts/build-embench-mycpu.sh) for RSD and run them on RSD Verilator (D-097: same source and flags on both cores).
# Usage: source scripts/ooo-env.sh && scripts/rsd-run-embench-mycpu.sh [bench ...]
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck disable=SC1091
source "$ROOT/scripts/ooo-env.sh" >/dev/null

LAB3="${LAB3:-$ROOT/../ca2026-mycpu}"
EMB="${EMB:-$ROOT/third_party/embench-iot}"
BOARD="$ROOT/bench/embench-mycpu"
BOARD_RSD="$ROOT/bench/embench-mycpu-rsd"
LAB_RT="$LAB3/software/runtime"
TC="$RSD_ROOT/Processor/Src/Verification/TestCode"
SRC="$RSD_ROOT/Processor/Src"
# PAD: bytes of .text put between rsd-crt.o and the bench (moves the code); OUT_RAW: where the logs go
PAD="${PAD:-0}"
OUT_RAW="${OUT_RAW:-$ROOT/comparison/raw/rsd-embench-mycpu-src}"
BIN_TO_HEX="$RSD_ROOT/Processor/Tools/TestDriver/BinaryToHex.py"
BIN_SIZE=65536
ROM_PAD=4096
MAX_INSN="${MAX_INSN:-40000000}"

CC=riscv64-unknown-elf-gcc
OBJCOPY=riscv64-unknown-elf-objcopy
OBJDUMP=riscv64-unknown-elf-objdump

DEFAULT_BENCHES=(aha-mont64 crc32 edn huffbench matmult-int nettle-aes nettle-sha256 nsichneu picojpeg qrduino sglib-combined slre statemate ud wikisort)
BENCHES=("${@:-${DEFAULT_BENCHES[@]}}")

# As build-embench-mycpu.sh, with the RSD mmio.h instead of Lab's (-I first) and no -DMYCPU-only runtime.
CFLAGS=(
  -O3 -fno-builtin
  -fno-stack-protector -fno-zero-initialized-in-bss
  -ffreestanding -nostdlib -nostdinc -nostartfiles
  -mstrict-align
  -march=rv32im_zicsr_zifencei -mabi=ilp32
  -static -std=gnu11 -Wall
  -DMYCPU -DCPU_MHZ=1 -DWARMUP_HEAT=1
  -DHAVE_BOARDSUPPORT_H
  -I"$BOARD_RSD"
  -isystem "$LAB_RT/include"
  -I"$BOARD" -I"$BOARD/include"
  -I"$EMB/support"
  -I"$EMB/config/riscv32/chips/generic"
  -I"$LAB_RT"
  -I"$TC"
)
LDFLAGS=(-static -nostdlib -nostartfiles -march=rv32im -mabi=ilp32 -T"$TC/rsd-ld.script" -L"$TC")

mkdir -p "$OUT_RAW"

build_one() {
  local b="$1" dir="$TC/Embench/$b"
  mkdir -p "$dir"
  cat > "$dir/serial.c" <<'EOT'
#include "rsd-serial.h"
void serial_out_char(char val)
{
    while (!rsd_serial_try_write(val)) {
    }
}
EOT
  local objs=() f base
  for f in "$EMB/src/$b"/*.c "$BOARD/main.c" "$BOARD/boardsupport.c" "$EMB/support/beebsc.c" \
           "$LAB_RT/libc.c" "$LAB_RT/printf.c" "$BOARD_RSD/port.c" "$dir/serial.c" "$TC/rsd-loader.c"; do
    base="$(basename "$f" .c)"
    "$CC" "${CFLAGS[@]}" -c "$f" -o "$dir/$base.o" 2>/dev/null
    objs+=("$dir/$base.o")
  done
  "$CC" "${CFLAGS[@]}" -x assembler-with-cpp -c "$TC/rsd-crt.s" -o "$dir/rsd-crt.o"
  local pad=()
  if [[ "$PAD" -gt 0 ]]; then
    printf '\t.text\n\t.skip %d\n' "$PAD" | "$CC" "${CFLAGS[@]}" -x assembler -c - -o "$dir/pad.o"
    pad=("$dir/pad.o")
  fi
  "$CC" "${LDFLAGS[@]}" -o "$dir/code.elf" "$dir/rsd-crt.o" "${pad[@]}" "${objs[@]}" -lgcc >"$dir/link.log" 2>&1 \
    || { echo "LINK_FAIL $b"; tail -n 15 "$dir/link.log"; return 1; }
  "$OBJDUMP" -D "$dir/code.elf" >"$dir/code.dump"
  head -c "$ROM_PAD" /dev/zero >"$dir/dummy_rom.bin"
  "$OBJCOPY" -O binary --strip-all --strip-debug \
    --only-section .text* --only-section .rodata* --only-section .srodata* \
    --only-section .eh_frame* --only-section .bss* --only-section .data* \
    --only-section .sbss* --only-section .sdata* \
    --set-start=4096 --pad-to=65536 \
    "$dir/code.elf" "$dir/code.rom.bin"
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
  printf 'perf: Cycles' >"$dir/serial.ref.txt"
}

run_one() {
  local b="$1" dir="$TC/Embench/$b" raw="$OUT_RAW/$b"
  mkdir -p "$raw"
  echo "=== build $b ==="
  build_one "$b" || return 1
  echo "=== sim $b ==="
  ( cd "$SRC"
    python3 ../Tools/TestDriver/RunTest.py --simulator=verilator -o \
      --max-test-instructions="$MAX_INSN" --serial-prefix \
      "Verification/TestCode/Embench/$b" >"$raw/run.log" 2>&1 ) || true
  cp -f "$dir/serial.out.txt" "$dir/verilator.log" "$dir/code.elf" "$raw/" 2>/dev/null || true
  python3 - "$b" "$raw" <<'PY'
import pathlib, re, sys
name, raw = sys.argv[1], pathlib.Path(sys.argv[2])
t = (raw / "serial.out.txt").read_text(errors="ignore") if (raw / "serial.out.txt").exists() else ""
c = re.search(r"perf: Cycles\s*:\s*(\d+)", t); i = re.search(r"perf: Instret\s*:\s*(\d+)", t)
ok = "Embench verify: OK" in t
if c and i:
    cy, ins = int(c.group(1)), int(i.group(1))
    row = f"| {name} | {cy} | {ins} | {ins/cy:.6f} | {'OK' if ok else 'FAIL'} |"
else:
    row = f"| {name} | — | — | — | no perf lines |"
(raw / "row.md").write_text(row + "\n"); print(row)
PY
}

for b in "${BENCHES[@]}"; do run_one "$b" || echo "| $b | build failed |"; done
