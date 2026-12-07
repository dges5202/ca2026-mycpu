#!/usr/bin/env bash
# Verify term-project toolchain. Exit 0 if required tools are present.
# Vivado is optional until the AMD download clears (D-006).
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck disable=SC1091
source "$ROOT/scripts/ooo-env.sh" >/dev/null

ok=0
fail=0
warn=0

check() {
  local name="$1"
  shift
  if "$@"; then
    echo "OK   $name"
    ok=$((ok + 1))
  else
    echo "FAIL $name"
    fail=$((fail + 1))
  fi
}

warn_check() {
  local name="$1"
  shift
  if "$@"; then
    echo "OK   $name"
    ok=$((ok + 1))
  else
    echo "WARN $name (optional / pending)"
    warn=$((warn + 1))
  fi
}

check "JDK" bash -c 'java -version 2>&1 | head -1 | grep -q 17'
check "Verilator 5.054" bash -c '"$RSD_VERILATOR_BIN" --version 2>&1 | grep -q 5.054'
check "Ubuntu RISC-V GCC (D-005)" bash -c '"${RSD_GCC_PREFIX}gcc" --version 2>&1 | head -1 | grep -q 13.2'
check "picolibc.specs" bash -c '"${RSD_GCC_PREFIX}gcc" --specs=picolibc.specs -### -x c /dev/null 2>&1 | grep -q picolibc'
check "RSD checkout" bash -c 'test -d "$RSD_ROOT/.git" && git -C "$RSD_ROOT" rev-parse --short HEAD | grep -q 3ac575a'
check "RSD Verilator model" test -x "$RSD_ROOT/Processor/Project/Verilator/obj_dir/VTestMain"

warn_check "Vivado 2024.2 (D-006)" bash -c 'test -x "${RSD_VIVADO_ROOT:-$HOME/.local/opt/Xilinx/Vivado/2024.2}/bin/vivado"'
warn_check "Konata" bash -c 'test -x "$HOME/.local/opt/konata/konata" || command -v konata >/dev/null'

echo "---"
echo "ok=$ok warn=$warn fail=$fail"
test "$fail" -eq 0
