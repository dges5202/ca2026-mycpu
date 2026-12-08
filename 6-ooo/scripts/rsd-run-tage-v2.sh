#!/usr/bin/env bash
# D-048: measure BPW-8 TinyTAGE v2 (timing/valid/u-bit fixes) vs freeze.
# Usage: source scripts/ooo-env.sh && scripts/rsd-run-tage-v2.sh
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck disable=SC1091
source "$ROOT/scripts/ooo-env.sh" >/dev/null

EXP="$ROOT/comparison/rsd-patches/experiments"
RSD="$RSD_ROOT"
SRC="$RSD/Processor/Src"
P1="$ROOT/comparison/rsd-patches/0001-ca2026-freeze.patch"
P2="$ROOT/comparison/rsd-patches/0002-ca2026-bench-minstret.patch"
PATCH="$EXP/BPW-8-tage4k-v2.patch"
RAW="$ROOT/comparison/raw"
RES="$ROOT/comparison/results/rsd-bpw8-tage4k-v2.md"

restore_freeze() {
  echo "Restoring freeze+0002..."
  git -C "$RSD" checkout -- .
  rm -f "$SRC/FetchUnit/Tage.sv"
  git -C "$RSD" apply "$P1"
  git -C "$RSD" apply "$P2"
  (cd "$SRC" && make -j"$(nproc)") >/dev/null || true
}
trap restore_freeze EXIT

apply_v2() {
  git -C "$RSD" checkout -- .
  rm -f "$SRC/FetchUnit/Tage.sv"
  git -C "$RSD" apply "$P1"
  git -C "$RSD" apply "$P2"
  git -C "$RSD" apply "$PATCH"
  # Prefer canonical Tage.sv from experiments/ (patch also embeds it)
  cp -f "$EXP/Tage.sv" "$SRC/FetchUnit/Tage.sv"
  (cd "$SRC" && make -j"$(nproc)")
}

if [[ "${SKIP_FREEZE:-0}" != "1" ]]; then
  echo "=== freeze CoreMark ×10 ==="
  restore_freeze
  "$ROOT/scripts/rsd-run-coremark-iters.sh" rsd-default-cm10-d048 10
  echo "=== freeze benches ==="
  "$ROOT/scripts/rsd-run-benches.sh" rsd-default-d048
else
  echo "=== skip freeze (reuse prior) ==="
  # Prefer d048, else d045/fixedlat
  if [[ ! -f "$RAW/rsd-default-cm10-d048/score.txt" ]]; then
    if [[ -f "$RAW/rsd-default-cm10-d045/score.txt" ]]; then
      mkdir -p "$RAW/rsd-default-cm10-d048"
      cp -f "$RAW/rsd-default-cm10-d045/"* "$RAW/rsd-default-cm10-d048/" 2>/dev/null || true
    fi
  fi
  if [[ ! -f "$RAW/rsd-default-d048/counters.md" ]]; then
    if [[ -f "$RAW/rsd-default-fixedlat/counters.md" ]]; then
      mkdir -p "$RAW/rsd-default-d048"
      cp -f "$RAW/rsd-default-fixedlat/"* "$RAW/rsd-default-d048/" 2>/dev/null || true
    fi
  fi
fi

echo "=== BPW-8 v2 apply + level-1 ==="
apply_v2
mkdir -p "$RAW/rsd-bpw8-tage4k-v2"
make -C "$SRC" test/level-1/run 2>&1 | tee "$RAW/rsd-bpw8-tage4k-v2/level1.log"
rg -q "Test Successful \\(test/level-1/run\\)" "$RAW/rsd-bpw8-tage4k-v2/level1.log"
echo "level-1: PASS" | tee "$RAW/rsd-bpw8-tage4k-v2/level1-pass.txt"

echo "=== BPW-8 v2 CoreMark ×10 ==="
"$ROOT/scripts/rsd-run-coremark-iters.sh" rsd-bpw8-tage4k-v2-cm10 10

echo "=== BPW-8 v2 benches ==="
"$ROOT/scripts/rsd-run-benches.sh" rsd-bpw8-tage4k-v2

python3 - <<'PY'
from pathlib import Path
import re
root = Path("/home/dges5202/Computer_architecture/homework/ca2026-ooo-mycpu")
raw = root / "comparison/raw"

def score(path):
    if not path.exists():
        return None, None
    t = path.read_text(errors="ignore")
    s = re.search(r"CoreMark/MHz:\s*([0-9.]+)", t)
    i = re.search(r"Fair IPC.*?:\s*([0-9.]+)", t)
    return (float(s.group(1)) if s else None, float(i.group(1)) if i else None)

def dhry(path):
    if not path.exists():
        return None
    t = path.read_text(errors="ignore")
    m = re.search(r"Dhrystone DMIPS/MHz:\s*([0-9.]+)", t)
    return float(m.group(1)) if m else None

def br_mpki(counters):
    if not counters.exists():
        return None
    t = counters.read_text(errors="ignore")
    # from extract table or raw
    m = re.search(r"br_mpki[\"']?\s*[:=]\s*([0-9.]+)", t)
    if m:
        return float(m.group(1))
    # markdown row: | name | commits | cycles | ipc | br_miss | br_mpki |
    m = re.search(r"\|\s*\S+\s*\|\s*\d+\s*\|\s*\d+\s*\|\s*[0-9.]+\s*\|\s*\d+\s*\|\s*([0-9.]+)", t)
    return float(m.group(1)) if m else None

sa, ia = score(raw / "rsd-default-cm10-d048/score.txt")
sb, ib = score(raw / "rsd-bpw8-tage4k-v2-cm10/score.txt")
da = dhry(raw / "rsd-default-d048/Dhrystone.serial.out.txt")
if da is None:
    da = dhry(raw / "rsd-default-d048/score.txt")
db = dhry(raw / "rsd-bpw8-tage4k-v2/Dhrystone.serial.out.txt")
if db is None:
    db = dhry(raw / "rsd-bpw8-tage4k-v2/score.txt")

def pct(a, b):
    if a is None or b is None or a == 0:
        return float("nan")
    return (b - a) / a * 100

lines = [
    "# BPW-8 TinyTAGE v2 vs freeze (D-048)",
    "",
    "Fixes vs D-041/D-045 RTL: Gshare-matched 1-cycle table latency, undelayed GH snapshot,",
    "valid bit on tagged entries, classic useful-bit policy. Patch: `BPW-8-tage4k-v2.patch`.",
    "",
    "## CoreMark ×10",
    "",
    "| Config | CoreMark/MHz | Fair IPC | Δ score | Δ IPC |",
    "|--------|-------------:|---------:|--------:|------:|",
    f"| freeze | {sa} | {ia} | — | — |",
    f"| TAGE v2 | {sb} | {ib} | {pct(sa,sb):+.3f}% | {pct(ia,ib):+.3f}% |",
    "",
    "## Dhrystone (1-iter style benches)",
    "",
    "| Config | DMIPS/MHz | Δ |",
    "|--------|----------:|--:|",
    f"| freeze | {da} | — |",
    f"| TAGE v2 | {db} | {pct(da,db):+.3f}% |",
    "",
    "Noise floor ~±2% (D-044). SW model said TAGE should beat gshare (D-047).",
    "",
]
(root / "comparison/results/rsd-bpw8-tage4k-v2.md").write_text("\n".join(lines) + "\n")
print("\n".join(lines))
PY
