#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# Generate the ACT4 tests for this core: verif/act4/mycpu-ooo, which is Lab 3's mycpu-t3 with 29 counters and 5-bit mhpmevent
# (D-116). The expected values come from Sail. Same framework commit, Sail and EXCLUDED as Lab 3.
# Usage: scripts/act4-build.sh <output directory>     -> <output>/mycpu-ooo/elfs
# ACT_DIR: a checkout of riscv-arch-test at the commit in $LAB3/tests/act4/VERSION. It is written to, so give a copy of Lab 3's.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT="$(realpath -m "$1")"
ACT_DIR="$(realpath "${ACT_DIR:?a copy of riscv-arch-test}")"
cd "$ROOT"; source scripts/ooo-env.sh > /dev/null
LAB3="$(realpath "${LAB3:-$ROOT/../ca2026-mycpu}")"
[[ "$(git -C "$ACT_DIR" rev-parse HEAD)" == "$(tr ' ' '\n' < "$LAB3/tests/act4/VERSION" | grep . | tail -1)" ]] || { echo "ACT_DIR is at another commit"; exit 1; }
export PATH="$LAB3/externals/sail-riscv/bin:$PATH"
N="$ROOT/verif/act4/mycpu-ooo"
make --no-print-directory -C "$ACT_DIR" elfs CONFIG_FILES="$N/test_config.yaml" WORKDIR="$OUT" JOBS="${JOBS:-4}" EXTENSIONS= \
  EXCLUDE_EXTENSIONS="$(awk '{ sub(/#.*/, "") } NF { printf "%s%s", sep, $1; sep = "," }' "$N/EXCLUDED")"
find "$OUT/mycpu-ooo/elfs" -name '*.elf' | awk -F/ '{ n[$(NF-1)]++ } END { for (s in n) { print s, n[s]; t += n[s] } print "total", t }' | sort
