#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# verilator --lint-only -Wall with the waivers of sim/lint.vlt. Usage: scripts/lint.sh <dir>...   (each with the sv/ of a
# build by scripts/build-bench-sim.sh). Exit status 1 if anything is reported.
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
source "$ROOT/scripts/ooo-env.sh" > /dev/null
bad=0
for d in "$@"; do
  if verilator --lint-only -Wall --top-module CoreSystem "$ROOT/sim/lint.vlt" "$d"/sv/*.sv; then echo "$d: clean"; else bad=1; fi
done
exit $bad
