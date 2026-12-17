#!/usr/bin/env bash
# Build Lab MyCPU dhrystone.c for RSD and run Verilator (same source as MyCPU freeze).
# Usage: source scripts/ooo-env.sh && scripts/rsd-run-mycpu-dhrystone.sh [LOOPS]
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck disable=SC1091
source "$ROOT/scripts/ooo-env.sh" >/dev/null

LOOPS="${1:-2000}"
LAB3="${LAB3:-$ROOT/../ca2026-mycpu}"
SRC_C="$LAB3/software/benchmarks/dhrystone/dhrystone.c"
LAB_RT="$LAB3/software/runtime"
BOARD="$ROOT/bench/mycpu-dhrystone-rsd"
TC="$RSD_ROOT/Processor/Src/Verification/TestCode"
SRC="$RSD_ROOT/Processor/Src"
OUT_DIR="$ROOT/comparison/raw/rsd-mycpu-dhrystone"
TEST_NAME=MycpuDhrystone
TEST_DIR="$TC/$TEST_NAME"
BIN_TO_HEX="$RSD_ROOT/Processor/Tools/TestDriver/BinaryToHex.py"
BIN_SIZE=65536
ROM_PAD=4096
MAX_INSN="${MAX_INSN:-20000000}"

test -f "$SRC_C" || { echo "missing $SRC_C (set LAB3)"; exit 1; }

CC=riscv64-unknown-elf-gcc
OBJCOPY=riscv64-unknown-elf-objcopy
OBJDUMP=riscv64-unknown-elf-objdump

mkdir -p "$TEST_DIR" "$OUT_DIR"

cat > "$TEST_DIR/serial.c" <<'EOF'
#include "rsd-serial.h"
void serial_out_char(char val)
{
    while (!rsd_serial_try_write(val)) {
    }
}
EOF

# Lab freestanding headers + our mmio.h; no picolibc (Lab printf is enough).
CFLAGS=(
  -O2 -fno-inline -fno-builtin
  -ffreestanding -nostdlib -nostartfiles
  -mstrict-align
  -march=rv32im_zicsr_zifencei -mabi=ilp32
  -std=gnu11 -Wall
  -DMYCPU -DLOOPS="$LOOPS"
  -isystem "$LAB_RT/include"
  -I"$BOARD"
  -I"$LAB_RT"
  -I"$TC"
)

LDFLAGS=(
  -static -nostdlib -nostartfiles
  -march=rv32im -mabi=ilp32
  -T"$TC/rsd-ld.script"
  -L"$TC"
)

echo "=== compile MyCPU dhrystone.c for RSD (LOOPS=$LOOPS) ==="
"$CC" "${CFLAGS[@]}" -c "$SRC_C" -o "$TEST_DIR/dhrystone.o"
"$CC" "${CFLAGS[@]}" -c "$BOARD/port.c" -o "$TEST_DIR/port.o"
"$CC" "${CFLAGS[@]}" -c "$LAB_RT/printf.c" -o "$TEST_DIR/printf.o"
"$CC" "${CFLAGS[@]}" -c "$TEST_DIR/serial.c" -o "$TEST_DIR/serial.o"
"$CC" "${CFLAGS[@]}" -x assembler-with-cpp -c "$TC/rsd-crt.s" -o "$TEST_DIR/rsd-crt.o"
"$CC" "${CFLAGS[@]}" -c "$TC/rsd-loader.c" -o "$TEST_DIR/rsd-loader.o"

"$CC" "${LDFLAGS[@]}" -o "$TEST_DIR/code.elf" \
  "$TEST_DIR/rsd-crt.o" "$TEST_DIR/rsd-loader.o" \
  "$TEST_DIR/dhrystone.o" "$TEST_DIR/port.o" "$TEST_DIR/printf.o" "$TEST_DIR/serial.o" \
  -lgcc

"$OBJDUMP" -d "$TEST_DIR/code.elf" > "$OUT_DIR/code.dump"
"$OBJCOPY" -O binary "$TEST_DIR/code.elf" "$TEST_DIR/code.rom.bin"
head -c "$ROM_PAD" /dev/zero > "$TEST_DIR/dummy_rom.bin"
cat "$TEST_DIR/dummy_rom.bin" "$TEST_DIR/code.rom.bin" > "$TEST_DIR/code.bin"
python3 "$BIN_TO_HEX" "$TEST_DIR/code.bin" "$TEST_DIR/code.hex" "$BIN_SIZE"

cat > "$TEST_DIR/cfg.xml" <<EOF
<?xml version='1.0' encoding='utf-8'?>
<Config>
  <MaxTestInstructions>${MAX_INSN}</MaxTestInstructions>
  <MaxNoCommitCycles>5000</MaxNoCommitCycles>
  <RegisterValues>
    <R10>0</R10>
    <PC>0x00001004</PC>
  </RegisterValues>
</Config>
EOF
# Prefix match: actual serial starts with this line.
printf 'Dhrystone(1.1-mc), %s passes' "$LOOPS" >"$TEST_DIR/serial.ref.txt"

echo "=== verilator run ==="
cd "$SRC"
set +e
python3 ../Tools/TestDriver/RunTest.py --simulator=verilator -o \
  --max-test-instructions="$MAX_INSN" \
  --serial-prefix \
  "Verification/TestCode/$TEST_NAME" \
  2>&1 | tee "$OUT_DIR/run.log"
rc=${PIPESTATUS[0]}
set -e

cp -f "$TEST_DIR/serial.out.txt" "$OUT_DIR/serial.out.txt" 2>/dev/null || true
cp -f "$TEST_DIR/verilator.log" "$OUT_DIR/verilator.log" 2>/dev/null || true

echo "=== serial (rc=$rc) ==="
cat "$OUT_DIR/serial.out.txt" 2>/dev/null || true
python3 - <<PY
import pathlib, re, sys
p = pathlib.Path("$OUT_DIR/serial.out.txt")
t = p.read_text(errors="ignore") if p.exists() else ""
m = re.search(r"perf: cycles (\d+)", t)
n = re.search(r"perf: instret (\d+)", t)
if m and n:
    c, i = int(m.group(1)), int(n.group(1))
    print(f"Fair IPC={i/c:.6f}  (instret={i}, cycles={c})")
else:
    print("no perf: lines found")
    sys.exit(1)
print("Wrote $OUT_DIR")
sys.exit($rc)
PY
