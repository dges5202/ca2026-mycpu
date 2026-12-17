#!/usr/bin/env bash
# Run riscv-tests (verif/riscv-tests/rv32um by default) on the spike ISA reference (D-052).
# Exit 0 only if every test passes. Each test must finish within TIMEOUT seconds.
#
# Usage: scripts/run-riscv-tests-spike.sh [test.S ...]
#   SPIKE=/path/to/spike  (default: ~/.local/opt/spike/bin/spike)
#   GCC_PREFIX=riscv64-unknown-elf-
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SPIKE="${SPIKE:-$HOME/.local/opt/spike/bin/spike}"
GCC_PREFIX="${GCC_PREFIX:-riscv64-unknown-elf-}"
TIMEOUT="${TIMEOUT:-60}"
ENV_S="$ROOT/verif/spike/env.S"
OUT="${OUT:-$ROOT/build/riscv-tests-spike}"
ISA="${ISA:-rv32im_zicsr}"   # matches the RV32IM + Zicsr comparison ISA (see AGENTS.md)

if [[ $# -eq 0 ]]; then
  set -- "$ROOT"/verif/riscv-tests/rv32ui/*.S "$ROOT"/verif/riscv-tests/rv32um/*.S
fi

mkdir -p "$OUT"
fail=0
for src in "$@"; do
  name="$(basename "$src" .S)"
  elf="$OUT/$name.elf"
  "${GCC_PREFIX}gcc" -march="$ISA" -mabi=ilp32 -nostdlib -static \
    -Wl,-e,_env_start -Wl,-Ttext-segment=0x80000000 \
    -I "$ROOT/verif/spike" -o "$elf" "$ENV_S" "$src"
  set +e
  timeout "$TIMEOUT" "$SPIKE" --isa=rv32im_zifencei -m0x80000000:0x100000 "$elf" >/dev/null 2>&1
  rc=$?
  set -e
  if [[ $rc -eq 0 ]]; then
    echo "PASS $name"
  else
    echo "FAIL $name (spike exit $rc)"
    fail=1
  fi
done
exit $fail
