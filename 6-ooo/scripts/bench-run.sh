#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# This project's bench-run.sh and BEN-04 (spec "Cycle accounting"): run every benchmark on a built harness and write its
# event counts over the timed region. Fails if a program fails, or if for any of them
#   cycles - cycles with a commit = the sum of the partition events
# is not exact, over the whole run and over the timed region.
# Usage: scripts/bench-run.sh <bench-sim> <ipc.csv> <events.csv>     (JOBS: programs at once, default 6)
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
[ $# -eq 3 ] || { sed -n '3,7p' "$0" >&2; exit 2; }
SW="$ROOT/build/bench-sw/sw/mycpu"
rm -f "$2" "$3"
logs="$(mktemp -d)"
trap 'rm -rf "$logs"' EXIT
"$ROOT/scripts/run-bench-sim.py" -j "${JOBS:-6}" --sim "$1" --out "$logs" --events "$3" \
  "$SW"/rv32im_zicsr/{dhrystone,coremark-pad0,coremark-pad644,coremark-pad1280}.elf "$SW"/rv32im_zicsr-rsdlayout/embench-*.elf > "$2"
echo "$(($(wc -l < "$3") - 1)) programs, every partition exact"
