#!/usr/bin/env bash
# Re-run BP experiments under fixed mem latency (D-042). Baseline may already exist.
# Usage: scripts/rsd-rerun-bp-fixed-latency.sh [--with-baseline]
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck disable=SC1091
source "$ROOT/scripts/ooo-env.sh" >/dev/null
RSD="$RSD_ROOT"
EXP="$ROOT/comparison/rsd-patches/experiments"
RAW="$ROOT/comparison/raw"
TAG="fixedlat"
WITH_BASELINE=0
[[ "${1:-}" == "--with-baseline" ]] && WITH_BASELINE=1

cd "$RSD"

apply_freeze_only() {
  git checkout -- Processor/Src Processor/Config
  rm -f Processor/Src/FetchUnit/Tage.sv
  git apply "$ROOT/comparison/rsd-patches/0001-ca2026-freeze.patch"
}

rebuild() {
  local name="$1"
  echo "=== rebuild ($name) ==="
  make -C "$RSD/Processor/Src" -j"$(nproc)" 2>&1 | tee "/tmp/rsd-rebuild-$name.log" | \
    rg -n "%Error|error:|Build Successful" | tail -8
  rg -q "Build Successful" "/tmp/rsd-rebuild-$name.log"
}

level1_gate() {
  local label="$1"
  echo "=== level-1 ($label) ==="
  mkdir -p "$RAW/$label"
  make -C "$RSD/Processor/Src" test/level-1/run 2>&1 | tee "$RAW/$label/level1.log"
  rg -q "Test Successful \\(test/level-1/run\\)" "$RAW/$label/level1.log"
  echo "level-1: PASS" | tee "$RAW/$label/level1-pass.txt"
}

run_one() {
  local label="$1"
  local patch="$2"
  echo
  echo "########## $label  (patch=${patch:-NONE}) ##########"
  mkdir -p "$RAW/$label"
  apply_freeze_only
  if [[ -n "$patch" ]]; then
    if [[ "$patch" == "BPW-8-tage4k.patch" ]]; then
      cp -f "$EXP/Tage.sv" Processor/Src/FetchUnit/Tage.sv
      # Apply non-Tage hunks from the patch (conf / BranchPredictor / Gshare / CoreSources)
      git apply --include='Processor/Src/Config/MicroArchConf.sv' \
                --include='Processor/Src/FetchUnit/BranchPredictor.sv' \
                --include='Processor/Src/FetchUnit/Gshare.sv' \
                --include='Processor/Src/Makefiles/CoreSources.inc.mk' \
                "$EXP/$patch"
    else
      git apply "$EXP/$patch"
    fi
  fi
  rebuild "$label"
  level1_gate "$label"
  "$ROOT/scripts/rsd-run-benches.sh" "$label"
}

SUMMARY="$RAW/fixedlat-summary.md"
{
  echo "# Fixed-latency BP re-run ($(date -Iseconds))"
  echo
  echo "Freeze includes D-042 \`MEM_LATENCY_SIM_LATENCY_FLUCTUATION_RANGE = 1\`."
  echo
} > "$SUMMARY"

if [[ "$WITH_BASELINE" -eq 1 ]]; then
  run_one "rsd-default-${TAG}" ""
  {
    echo "## rsd-default-${TAG}"
    echo "- patch: freeze only"
    echo "- level-1: PASS"
    echo
    cat "$RAW/rsd-default-${TAG}/counters.md"
    echo
  } >> "$SUMMARY"
fi

declare -a LABELS=(
  "rsd-bpw3-btb-tag8-${TAG}"
  "rsd-bpw7-ras-restore-${TAG}"
  "rsd-bpw6-7-fetch-ras-${TAG}"
  "rsd-bpw4-btb-alloc-nt-${TAG}"
  "rsd-bpw1-no-wrongpath-update-${TAG}"
  "rsd-bpw6-7-1-stack-${TAG}"
  "rsd-bpw2-pht-rmw-${TAG}"
  "rsd-bpw8-tage4k-${TAG}"
)
declare -a PATCHES=(
  "BPW-3-btb-tag8.patch"
  "BPW-7-ras-restore.patch"
  "BPW-6-7-fetch-ras.patch"
  "BPW-4-btb-alloc-not-taken.patch"
  "BPW-1-no-wrongpath-update.patch"
  "BPW-6-7-1-stack.patch"
  "BPW-2-pht-rmw.patch"
  "BPW-8-tage4k.patch"
)

for i in "${!LABELS[@]}"; do
  run_one "${LABELS[$i]}" "${PATCHES[$i]}"
  {
    echo "## ${LABELS[$i]}"
    echo "- patch: \`${PATCHES[$i]}\`"
    echo "- level-1: PASS"
    echo
    cat "$RAW/${LABELS[$i]}/counters.md"
    echo
  } >> "$SUMMARY"
done

apply_freeze_only
rebuild freeze-final
echo "Done. Summary: $SUMMARY"
