#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# The whole verification list (docs/03-verification.md) for one configuration.
# Usage: scripts/verify-config.sh <configuration> <build directory>     logs: ../results/tests/<configuration>-<test>.log
# LOGS: another directory for the logs. ACT_ELFS: the output of scripts/act4-build.sh (<output>/mycpu-ooo/elfs).
# STEPS: some of "lint act4 golden random rv32emu cosim unit" (default: all). An existing bench-sim in the build directory is used.
# JOBS: simulations at a time (default 4). Two configurations at once need two copies of the repository, as sbt locks one.
set -uo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
export LAB3="$(realpath "${LAB3:-$ROOT/../ca2026-mycpu}")"
source scripts/ooo-env.sh > /dev/null
c="$1"; d="$(realpath -m "$2")"; L="$(realpath -m "${LOGS:-$ROOT/../results/tests}")"; mkdir -p "$d" "$L"
ACT_ELFS="${ACT_ELFS:-build/act4/mycpu-ooo/elfs}"; J="${JOBS:-4}"
DHRY="${DHRY:-build/bench-sw/sw/mycpu/rv32im_zicsr/dhrystone.elf}"
steps="${STEPS:-lint act4 golden random rv32emu cosim unit}"
bad=0
step() { # step <name> <command>...: runs it, keeps its output and says how it ended
  local n="$1" s=$SECONDS; shift
  [[ " $steps " == *" $n "* ]] || return 0
  { echo "# $c, $n: $*"; "$@"; echo "# exit $?"; } > "$L/$c-$n.log" 2>&1
  if tail -1 "$L/$c-$n.log" | grep -q '^# exit 0$'; then echo "PASS $c $n ($((SECONDS - s)) s)"; else echo "FAIL $c $n ($((SECONDS - s)) s)"; return 1; fi
}
random() { scripts/golden-random.py "$d/random" 12 1 && scripts/golden-cosim.sh "$d/bench-sim" "$d"/random/*.elf; }
[[ -x "$d/bench-sim" ]] || CONFIG="$c" scripts/build-bench-sim.sh "$d" || [[ -x "$d/bench-sim" ]] || exit 1
pids=()
step lint scripts/lint.sh "$d" & pids+=($!)
step golden scripts/golden-cosim.sh "$d/bench-sim" "$DHRY" & pids+=($!)
(r=0; step act4 scripts/act4-run.py "$d/bench-sim" "$ACT_ELFS" -j "$J" || r=1
 step random random || r=1
 step rv32emu scripts/rv32emu-compare.py "$d/bench-sim" -j "$J" || r=1; exit $r) & pids+=($!)
for p in "${pids[@]}"; do wait "$p" || bad=1; done
export SPEC_CONFIG="$c"
step cosim sbt -batch "testOnly ooo.RiscvTestsCosimSpec" || bad=1
step unit sbt -batch "testOnly * -ooo.RiscvTestsCosimSpec -ooo.BenchRunSpec -ooo.EmbenchRunSpec -ooo.LatencyProbeSpec" || bad=1
exit $bad
