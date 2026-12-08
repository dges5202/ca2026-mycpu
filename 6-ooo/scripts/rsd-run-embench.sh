#!/usr/bin/env bash
# Build Embench integer benches for RSD and run Verilator (fair IPC via serial).
# Usage: source scripts/ooo-env.sh && scripts/rsd-run-embench.sh [bench ...]
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck disable=SC1091
source "$ROOT/scripts/ooo-env.sh" >/dev/null

EMB="${EMB:-$ROOT/third_party/embench-iot}"
BOARD="$ROOT/bench/embench-rsd"
TC="$RSD_ROOT/Processor/Src/Verification/TestCode"
SRC="$RSD_ROOT/Processor/Src"
EMB_TEST="$TC/Embench"
OUT_RAW="$ROOT/comparison/raw/rsd-embench-run"
RES="$ROOT/comparison/results/rsd-embench-run.md"
BIN_TO_HEX="$RSD_ROOT/Processor/Tools/TestDriver/BinaryToHex.py"
BIN_SIZE=65536
ROM_PAD=4096
MAX_INSN="${MAX_INSN:-20000000}"

CC=riscv64-unknown-elf-gcc
OBJCOPY=riscv64-unknown-elf-objcopy
OBJDUMP=riscv64-unknown-elf-objdump

DEFAULT_BENCHES=(
  crc32 matmult-int aha-mont64 edn ud slre statemate
  nettle-sha256 huffbench
)
BENCHES=("${@:-${DEFAULT_BENCHES[@]}}")

CFLAGS=(
  -g -O3
  -fno-stack-protector
  -fno-zero-initialized-in-bss
  -ffreestanding -fno-builtin
  -nostdlib -nodefaultlibs -nostartfiles
  -mstrict-align
  -march=rv32im_zicsr_zifencei -mabi=ilp32
  --specs=picolibc.specs
  -DCPU_MHZ=1 -DWARMUP_HEAT=1
  -DHAVE_BOARDSUPPORT_H
  -I"$BOARD"
  -I"$EMB/support"
  -I"$EMB/config/riscv32/chips/generic"
  -I"$TC"
)
# Soft-float: EXTRA_LIBS="-lm" and preferably LDSCRIPT=.../rsd-ld-embench.script (60 KiB ROM)
EXTRA_LIBS=( ${EXTRA_LIBS:-} )
LDSCRIPT="${LDSCRIPT:-$TC/rsd-ld.script}"
# Ensure INCLUDE rsd-memory-map.ld resolves: keep a copy next to default script if needed.
if [[ "$LDSCRIPT" == "$BOARD/rsd-ld-embench.script" ]]; then
  cp -f "$BOARD/rsd-ld-embench.script" "$TC/rsd-ld-embench.script"
  LDSCRIPT="$TC/rsd-ld-embench.script"
fi
LDFLAGS=(
  -static -nostdlib -nodefaultlibs -nostartfiles
  -march=rv32im -mabi=ilp32
  --specs=picolibc.specs
  -T"$LDSCRIPT"
  -L"$TC"
  "${EXTRA_LIBS[@]}"
  -lc -lgcc
)

mkdir -p "$OUT_RAW" "$EMB_TEST"

build_hex() {
  local b="$1"
  local dir="$EMB_TEST/$b"
  mkdir -p "$dir"
  local objs=() f base
  for f in "$EMB/src/$b"/*.c \
           "$BOARD/main.c" \
           "$EMB/support/beebsc.c" \
           "$BOARD/boardsupport.c" \
           "$TC/rsd-loader.c"; do
    base="$(basename "$f" .c)"
    "$CC" "${CFLAGS[@]}" -c "$f" -o "$dir/$base.o"
    objs+=("$dir/$base.o")
  done
  "$CC" "${CFLAGS[@]}" -x assembler-with-cpp -c "$TC/rsd-crt.s" -o "$dir/rsd-crt.o"
  if ! "$CC" -o "$dir/code.elf" "$dir/rsd-crt.o" "${objs[@]}" "${LDFLAGS[@]}" \
      >"$dir/link.log" 2>&1; then
    echo "LINK_FAIL $b" >&2
    tail -20 "$dir/link.log" >&2 || true
    return 1
  fi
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
  cat >"$dir/cfg.xml" <<EOF
<?xml version='1.0' encoding='utf-8'?>
<Config>
  <MaxTestInstructions>${MAX_INSN}</MaxTestInstructions>
  <MaxNoCommitCycles>2000</MaxNoCommitCycles>
  <RegisterValues>
    <R10>0</R10>
    <PC>0x00001004</PC>
  </RegisterValues>
</Config>
EOF
  # Preferential serial match: allow extra output after this prefix.
  printf 'RSD benchmark:' >"$dir/serial.ref.txt"
}

run_one() {
  local b="$1"
  local dir="$EMB_TEST/$b"
  local raw="$OUT_RAW/$b"
  mkdir -p "$raw"
  echo "=== build $b ==="
  build_hex "$b"
  echo "=== sim $b ==="
  cd "$SRC"
  set +e
  python3 ../Tools/TestDriver/RunTest.py --simulator=verilator -o \
    --max-test-instructions="$MAX_INSN" \
    --serial-prefix \
    "Verification/TestCode/Embench/$b" \
    2>&1 | tee "$raw/run.log"
  local rc=${PIPESTATUS[0]}
  set -e
  cp -f "$dir/verilator.log" "$raw/" 2>/dev/null || true
  cp -f "$dir/serial.out.txt" "$raw/" 2>/dev/null || true
  cp -f "$dir/code.elf" "$raw/" 2>/dev/null || true
  python3 - "$b" "$raw" "$rc" <<'PY'
import pathlib, re, sys
name, raw, rc = sys.argv[1], pathlib.Path(sys.argv[2]), int(sys.argv[3])
serial = (raw / "serial.out.txt").read_text(errors="ignore") if (raw / "serial.out.txt").exists() else ""
m = re.search(
    r"RSD benchmark: iterations=(\d+) cycles=0x([0-9a-fA-F]+) instret=0x([0-9a-fA-F]+)",
    serial,
)
ok = "OK" if "Embench verify: OK" in serial else ("FAIL" if "Embench verify: FAIL" in serial else "NO_VERIFY")
if not m:
    print(f"| {name} | — | — | — | {ok} | rc={rc} |")
    (raw / "row.md").write_text(f"| {name} | — | — | — | {ok} | rc={rc} |\n")
    sys.exit(0)
cycles, instret = int(m.group(2), 16), int(m.group(3), 16)
ipc = instret / cycles if cycles else float("nan")
print(f"| {name} | {cycles} | {instret} | {ipc:.6f} | {ok} | rc={rc} |")
(raw / "row.md").write_text(
    f"| {name} | {cycles} | {instret} | {ipc:.6f} | {ok} | rc={rc} |\n"
)
(raw / "score.txt").write_text(
    f"Fair IPC (Δminstret/Δmcycle): {ipc:.6f} ({instret} instret, {cycles} cycles)\n"
)
PY
}

{
  echo "# Embench Verilator timed run (freeze, D-046)"
  echo
  echo "Board: \`bench/embench-rsd/\` (mcycle/minstret triggers). MAX_INSN=$MAX_INSN."
  echo "Benches: ${BENCHES[*]}"
  echo
  echo "| Bench | Cycles | Instret | Fair IPC | Verify | RunTest |"
  echo "|-------|-------:|--------:|---------:|--------|---------|"
} >"$RES"

for b in "${BENCHES[@]}"; do
  # run_one prints the markdown row; avoid duplicating build noise into RES
  row="$(run_one "$b" | tee /dev/stderr | rg '^\| ' || true)"
  [[ -n "$row" ]] && echo "$row" >>"$RES"
done

{
  echo
  echo "## Notes"
  echo
  echo "- Raw: \`comparison/raw/rsd-embench-run/<bench>/\`"
  echo "- Test dirs (gitignored via third_party/rsd): \`Verification/TestCode/Embench/\`"
  echo "- Soft-float benches still excluded."
} >>"$RES"

echo "Wrote $RES"
cat "$RES"
