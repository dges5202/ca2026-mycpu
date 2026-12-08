#!/usr/bin/env bash
# D-045: re-measure freeze vs BPW-8 TinyTAGE at CoreMark ITERATIONS=10 (warm-up).
# Usage: source scripts/ooo-env.sh && scripts/rsd-run-tage-cm10.sh
# Env: SKIP_FREEZE_CM10=1 to reuse comparison/raw/rsd-default-cm10-d045
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck disable=SC1091
source "$ROOT/scripts/ooo-env.sh" >/dev/null

EXP="$ROOT/comparison/rsd-patches/experiments"
RSD="$RSD_ROOT"
SRC="$RSD/Processor/Src"
P1="$ROOT/comparison/rsd-patches/0001-ca2026-freeze.patch"
P2="$ROOT/comparison/rsd-patches/0002-ca2026-bench-minstret.patch"

restore_freeze() {
  echo "Restoring freeze+0002..."
  git -C "$RSD" checkout -- .
  rm -f "$SRC/FetchUnit/Tage.sv"
  git -C "$RSD" apply "$P1"
  git -C "$RSD" apply "$P2"
  cd "$SRC" && make -j"$(nproc)"
}
trap restore_freeze EXIT

if [[ "${SKIP_FREEZE_CM10:-0}" != "1" ]]; then
  echo "=== 1/2 freeze CoreMark ×10 ==="
  "$ROOT/scripts/rsd-run-coremark-iters.sh" rsd-default-cm10-d045 10
else
  echo "=== 1/2 skip (reuse rsd-default-cm10-d045) ==="
  test -f "$ROOT/comparison/raw/rsd-default-cm10-d045/score.txt"
fi

echo "=== Apply BPW-8 TinyTAGE ==="
git -C "$RSD" apply "$EXP/BPW-8-tage4k.patch"
test -f "$SRC/FetchUnit/Tage.sv"
cd "$SRC" && make -j"$(nproc)"

echo "=== 2/2 BPW-8 CoreMark ×10 ==="
"$ROOT/scripts/rsd-run-coremark-iters.sh" rsd-bpw8-tage4k-cm10-d045 10

python3 - <<PY
from pathlib import Path
import re
root = Path("$ROOT")
a = (root / "comparison/raw/rsd-default-cm10-d045/score.txt").read_text()
b = (root / "comparison/raw/rsd-bpw8-tage4k-cm10-d045/score.txt").read_text()
def score(t):
    m = re.search(r"CoreMark/MHz:\s*([0-9.]+)", t)
    return float(m.group(1)) if m else None
def ipc(t):
    m = re.search(r"Fair IPC.*?:\s*([0-9.]+)", t)
    return float(m.group(1)) if m else None
sa, sb = score(a), score(b)
ia, ib = ipc(a), ipc(b)
delta = (sb - sa) / sa * 100 if sa and sb else float("nan")
idelta = (ib - ia) / ia * 100 if ia and ib else float("nan")
out = root / "comparison/results/rsd-bpw8-tage4k-cm10.md"
out.write_text(
    f"# BPW-8 TinyTAGE @ CoreMark ×10 (D-045)\\n\\n"
    f"| Config | CoreMark/MHz | Fair IPC |\\n|--------|-------------:|---------:|\\n"
    f"| freeze | {sa} | {ia} |\\n"
    f"| BPW-8  | {sb} | {ib} |\\n"
    f"| Δ      | {delta:+.3f}% | {idelta:+.3f}% |\\n\\n"
    f"1-iter fixed-lat was **−7.55%** (D-042). This run checks predictor warm-up.\\n"
    f"Compare to layout noise floor ~±2% ([D-044](rsd-pad-noise.md)).\\n"
)
print(out.read_text())
PY
