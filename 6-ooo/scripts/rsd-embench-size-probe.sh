#!/usr/bin/env bash
# D-046: link Embench integer benches with RSD crt/loader/ldscript; report sizes.
# Does not run Verilator — size/link only.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck disable=SC1091
source "$ROOT/scripts/ooo-env.sh" >/dev/null

EMB="${EMB:-$ROOT/third_party/embench-iot}"
BOARD="$ROOT/bench/embench-rsd"
TC="$RSD_ROOT/Processor/Src/Verification/TestCode"
OUT="$ROOT/comparison/raw/rsd-embench-size"
RES="$ROOT/comparison/results/rsd-embench-size.md"
mkdir -p "$OUT"

CC=riscv64-unknown-elf-gcc
OBJDUMP=riscv64-unknown-elf-objdump
SIZE=riscv64-unknown-elf-size

# RSD-matched flags (same family as CoreMark Makefile.inc)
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
LDFLAGS=(
  -static -nostdlib -nodefaultlibs -nostartfiles
  -march=rv32im -mabi=ilp32
  --specs=picolibc.specs
  -T"$TC/rsd-ld.script"
  -L"$TC"
  -lc -lgcc
)

# Integer-first set (+ a few large ones). Soft-float group excluded.
BENCHES=(
  aha-mont64 crc32 edn matmult-int nettle-aes nettle-sha256
  nsichneu picojpeg qrduino sglib-combined slre statemate ud
  huffbench wikisort
)

build_one() {
  local b="$1"
  local dir="$OUT/$b"
  mkdir -p "$dir"
  local srcs=("$EMB/src/$b"/*.c)
  # support
  local objs=()
  local f base
  for f in "${srcs[@]}" \
           "$EMB/support/main.c" \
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
    echo "LINK_FAIL $b"
    return 1
  fi
  "$SIZE" -A "$dir/code.elf" >"$dir/size-A.txt"
  "$SIZE" "$dir/code.elf" >"$dir/size.txt"
  "$OBJDUMP" -h "$dir/code.elf" >"$dir/sections.txt"
  # ROM payload ≈ text+rodata+data (AT>ROM); RSD script caps ROM MEMORY at 32 KiB
  python3 - "$dir" "$b" <<'PY'
import pathlib, re, sys
d, name = pathlib.Path(sys.argv[1]), sys.argv[2]
text = (d / "size-A.txt").read_text()
def sec(n):
    m = re.search(rf"^{n}\s+(\d+)", text, re.M)
    return int(m.group(1)) if m else 0
t, r, dsec, bss = sec(".text"), sec(".rodata")+sec(".srodata"), sec(".data")+sec(".sdata"), sec(".bss")+sec(".sbss")
rom = t + r + dsec  # loaded image into ROM
ram = dsec + bss
ok = "OK" if rom <= 32 * 1024 and ram <= 32 * 1024 else "OVER"
print(f"| {name} | {t} | {r} | {dsec} | {bss} | {rom} | {ram} | {ok} |")
(d / "row.md").write_text(
    f"| {name} | {t} | {r} | {dsec} | {bss} | {rom} | {ram} | {ok} |\n"
)
PY
}

{
  echo "# Embench size probe on RSD link (D-046)"
  echo
  echo "Linker: \`rsd-ld.script\` — **ROM MEMORY = min(RSD_ROM_SIZE, 32 KiB)**, RAM 32 KiB."
  echo "Flags: rv32im + picolibc specs, RSD crt/loader, \`bench/embench-rsd/boardsupport.c\`."
  echo "Soft-float benches (cubic/minver/nbody/st) excluded from this probe."
  echo
  echo "| Bench | .text | .rodata | .data | .bss | ROM load | RAM | Fit? |"
  echo "|-------|------:|--------:|------:|-----:|---------:|----:|------|"
} >"$RES"

fail=0
for b in "${BENCHES[@]}"; do
  echo "=== $b ==="
  if build_one "$b" >/dev/null; then
    tee -a "$RES" <"$OUT/$b/row.md"
  else
    echo "| $b | — | — | — | — | — | — | LINK_FAIL |" | tee -a "$RES"
    fail=1
  fi
done

{
  echo
  echo "## Notes"
  echo
  echo "- Raw objects/ELFs: \`comparison/raw/rsd-embench-size/<bench>/\`."
  echo "- Next: Verilator smoke on OK benches; print fair IPC from boardsupport counters."
  echo "- If large benches OVER 32 KiB ROM region, either enlarge \`rsd-ld.script\` MEMORY for"
  echo "  Embench-only builds or exclude them from geo-mean."
} >>"$RES"

echo "Wrote $RES"
exit 0
# keep exit 0 even if some fail — report is the deliverable
