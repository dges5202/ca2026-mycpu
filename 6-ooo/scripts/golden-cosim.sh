#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# Every commit and trap of a run against Lab 3's golden model of T3 (tools/golden).
# Usage: scripts/golden-cosim.sh <bench-sim> <program.elf>...     LAB3: the Lab 3 repository, built (default ../ca2026-mycpu)
# KEEP=<dir> keeps the logs (about 80 bytes a record).
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
sim="$(realpath "$1")"; shift
export LAB3="$(realpath "${LAB3:-$ROOT/../ca2026-mycpu}")"
dir="${KEEP:-$(mktemp -d)}"; mkdir -p "$dir"
[[ -n "${KEEP:-}" ]] || trap 'rm -rf "$dir"' EXIT
pairs=()
for elf in "$@"; do
  elf="$(realpath "$elf")"; log="$dir/$(basename "$elf" .elf).log"
  "$sim" "$elf" 400000000 +full +commits=0:400000000 "+events=$log" > "$log.out" || echo "$elf: exit $?"
  pairs+=("$elf" "$log")
done
cd "$ROOT"; source scripts/ooo-env.sh > /dev/null
jar="$ROOT/tools/golden/target/classpath.txt"
if [[ ! -s "$jar" || tools/golden/src/main/scala/GoldenCheck.scala -nt "$jar" || build.sbt -nt "$jar" ]]; then
  sbt -batch "golden/compile" "export golden/Runtime/fullClasspath" | tee "$jar.log" | grep -a 'error' || true
  tail -1 "$jar.log" > "$jar"
fi
java -cp "$(cat "$jar")" golden.GoldenCheck "${pairs[@]}"
