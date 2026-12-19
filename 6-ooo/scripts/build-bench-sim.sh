#!/usr/bin/env bash
# Build the C++ benchmark harness (sim/bench_main.cpp) around the current CoreSystem (D-102).
# Usage: scripts/build-bench-sim.sh [output directory, default build/bench-sim]   -> <output>/bench-sim
# CONFIG: configuration name (CoreConfig.named), default RsdMatched; give the others their own output directory.
# BP_NOGATE=1 builds without the D-098 PHT gate. JOBS: compiler processes (default 6).
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
source scripts/ooo-env.sh > /dev/null
OUT="$(realpath -m "${1:-build/bench-sim}")"
mkdir -p "$OUT"
rm -rf "$OUT/sv" "$OUT/obj" "$OUT/bench-sim"
sbt -batch "runMain ooo.soc.EmitCoreSystem $OUT/sv ${CONFIG:-RsdMatched}" > "$OUT/emit.log" 2>&1 || { tail -30 "$OUT/emit.log"; exit 1; }
export OBJCACHE=
SLOTS=$(grep -o 'io_commitTrace_[0-9]*_valid' "$OUT/sv/CoreSystem.sv" | sort -u | wc -l)
verilator --cc --exe --build --assert -j "${JOBS:-6}" -O3 --output-split 20000 --output-split-cfuncs 2000 \
  -Wno-fatal -Wno-lint -Wno-style --top-module CoreSystem --Mdir "$OUT/obj" -o "$OUT/bench-sim" \
  -CFLAGS "-O2 -std=c++17 -DCOMMIT_WIDTH=$SLOTS" -MAKEFLAGS "OPT_FAST=-O2 OPT_SLOW=-O1" \
  "$ROOT/sim/bench_main.cpp" "$OUT"/sv/*.sv > "$OUT/verilate.log" 2>&1 || { tail -30 "$OUT/verilate.log"; exit 1; }
git -C "$ROOT" describe --always --dirty > "$OUT/version.txt"
echo "Built $OUT/bench-sim ${CONFIG:-RsdMatched} ($(cat "$OUT/version.txt"))"
