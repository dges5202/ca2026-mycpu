#!/usr/bin/env bash
# Environment for the CA2026 OoO MyCPU term project (WSL).
# Decisions: D-005 (Ubuntu riscv64-unknown-elf-gcc + picolibc for both cores'
# comparison builds; supersedes D-002), D-003 (RSD manual in WSL),
# D-006 / D-069 (Vivado ML 2024.2 under ~/Xilinx).
#
# Usage:
#   source /path/to/ca2026-mycpu/6-ooo/scripts/ooo-env.sh
#
# Lab 3 tools (JDK, Verilator, xPack) still come from ~/t1-tidy/lab3-env.sh;
# comparison GCC is Ubuntu's, not xPack.

# Do not `set -e` here: this file is meant to be sourced.
_OOO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
export OOO_ROOT="$_OOO_ROOT"

# shellcheck disable=SC1090
source "$HOME/t1-tidy/lab3-env.sh"

export RSD_ROOT="${RSD_ROOT:-$OOO_ROOT/third_party/rsd}"
export RSD_GCC_PATH="${RSD_GCC_PATH:-/usr/bin}"
export RSD_GCC_PREFIX="${RSD_GCC_PREFIX:-riscv64-unknown-elf-}"
export RSD_VERILATOR_BIN="${RSD_VERILATOR_BIN:-$HOME/.local/opt/verilator/bin/verilator}"
# Alias for MyCPU comparison software (same toolchain as RSD).
export OOO_GCC_PATH="${OOO_GCC_PATH:-$RSD_GCC_PATH}"
export OOO_GCC_PREFIX="${OOO_GCC_PREFIX:-$RSD_GCC_PREFIX}"

# D-006 / D-069 Vivado 2024.2 path.
export RSD_VIVADO_ROOT="${RSD_VIVADO_ROOT:-$HOME/Xilinx/Vivado/2024.2}"
if [[ -d "$RSD_VIVADO_ROOT/bin" ]]; then
  export PATH="$RSD_VIVADO_ROOT/bin:$PATH"
fi
# User-space en_US.UTF-8 locale for Vivado rdiArgs.sh (WSL).
if [[ -d "$HOME/locale" ]]; then
  export LOCPATH="$HOME/locale"
fi
# Ubuntu 24.04: Vivado often needs libtinfo.so.5 (AR#76616); kept under ~/.local/lib.
if [[ -e "$HOME/.local/lib/libtinfo.so.5" ]]; then
  export LD_LIBRARY_PATH="$HOME/.local/lib${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}"
fi

if [[ -f "$RSD_ROOT/Processor/Tools/SetEnv/MySetEnv.sh" ]]; then
  # shellcheck disable=SC1090
  source "$RSD_ROOT/Processor/Tools/SetEnv/MySetEnv.sh"
fi

echo "OOO_ROOT=$OOO_ROOT"
echo "RSD_ROOT=$RSD_ROOT"
echo "RSD_GCC_PATH=$RSD_GCC_PATH  prefix=$RSD_GCC_PREFIX"
echo "RSD_VERILATOR_BIN=$RSD_VERILATOR_BIN"
echo "RSD_VIVADO_ROOT=$RSD_VIVADO_ROOT$([[ -x $RSD_VIVADO_ROOT/bin/vivado ]] && echo ' [installed]' || echo ' [pending download]')"
command -v "${RSD_GCC_PREFIX}gcc" >/dev/null && "${RSD_GCC_PREFIX}gcc" --version | head -1
"$RSD_VERILATOR_BIN" --version | head -1
