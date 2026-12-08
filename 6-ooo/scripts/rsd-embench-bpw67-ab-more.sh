#!/usr/bin/env bash
# Embench A/B for benches not in the first 9-set; merge into rsd-embench-bpw6-7.md
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck disable=SC1091
source "$ROOT/scripts/ooo-env.sh" >/dev/null

export BENCHES="${BENCHES:-matmult-int aha-mont64 ud statemate nettle-aes qrduino}"
# Reuse main A/B script by overriding benches via rewriting — call inline
RSD="$RSD_ROOT"
SRC="$RSD/Processor/Src"
P1="$ROOT/comparison/rsd-patches/0001-ca2026-freeze.patch"
P2="$ROOT/comparison/rsd-patches/0002-ca2026-bench-minstret.patch"
BPW="$ROOT/comparison/rsd-patches/experiments/BPW-6-7-fetch-ras.patch"
MAX_INSN="${MAX_INSN:-80000000}"
read -r -a BENCH_ARR <<<"$BENCHES"

restore_freeze() {
  git -C "$RSD" checkout -- .
  rm -f "$SRC/FetchUnit/Tage.sv"
  git -C "$RSD" apply "$P1"
  git -C "$RSD" apply "$P2"
  (cd "$SRC" && make -j"$(nproc)") >/dev/null
}
trap restore_freeze EXIT

run_label() {
  local label="$1"
  local out="$ROOT/comparison/raw/rsd-embench-$label"
  mkdir -p "$out"
  for b in "${BENCH_ARR[@]}"; do
    echo "=== $label / $b ==="
    MAX_INSN="$MAX_INSN" "$ROOT/scripts/rsd-run-embench.sh" "$b" >/tmp/embench-more-$label-$b.log 2>&1 || true
    mkdir -p "$out/$b"
    src="$ROOT/comparison/raw/rsd-embench-run/$b"
    cp -f "$src/serial.out.txt" "$src/score.txt" "$src/verilator.log" "$out/$b/" 2>/dev/null || true
    rg -n '^\| ' /tmp/embench-more-$label-$b.log | tail -1 || true
  done
}

echo "=== freeze more ==="
run_label "ab-freeze"
echo "=== BPW-6+7 more ==="
git -C "$RSD" apply "$BPW"
(cd "$SRC" && make -j"$(nproc)")
run_label "ab-bpw67"

python3 - <<'PY'
import math, pathlib, re
root = pathlib.Path("/home/dges5202/Computer_architecture/homework/ca2026-ooo-mycpu")
# union of all benches present under ab-freeze
freeze_dir = root / "comparison/raw/rsd-embench-ab-freeze"
bpw_dir = root / "comparison/raw/rsd-embench-ab-bpw67"
benches = sorted({p.name for p in freeze_dir.iterdir() if p.is_dir()} |
                 {p.name for p in bpw_dir.iterdir() if p.is_dir()})

def load(base, b):
    p = base / b / "serial.out.txt"
    if p.exists():
        t = p.read_text(errors="ignore")
        m = re.search(r"cycles=0x([0-9a-fA-F]+) instret=0x([0-9a-fA-F]+)", t)
        if m:
            c,i=int(m.group(1),16),int(m.group(2),16)
            return i/c
    p2 = base / b / "score.txt"
    if p2.exists():
        m = re.search(r"Fair IPC.*?([0-9.]+)", p2.read_text())
        if m:
            return float(m.group(1))
    return None

rows=[]
for b in benches:
    a, x = load(freeze_dir,b), load(bpw_dir,b)
    if a is None or x is None:
        continue
    rows.append((b,a,x,(x-a)/a*100))
rows.sort(key=lambda r: r[0])
g_a = math.exp(sum(math.log(r[1]) for r in rows)/len(rows))
g_b = math.exp(sum(math.log(r[2]) for r in rows)/len(rows))
g_d = (g_b-g_a)/g_a*100
lines=[
"# Embench A/B: freeze vs BPW-6+7 (full integer set)",
"",
f"n={len(rows)} benches (merged first wave + remainder).",
"",
"| Bench | Freeze IPC | BPW-6+7 IPC | Δ |",
"|-------|----------:|------------:|--:|",
]
for b,a,x,d in rows:
    lines.append(f"| {b} | {a:.6f} | {x:.6f} | {d:+.3f}% |")
lines += [
"",
f"**Geo-mean freeze:** {g_a:.6f}",
f"**Geo-mean BPW-6+7:** {g_b:.6f}",
f"**Geo-mean Δ:** {g_d:+.3f}%",
"",
"Noise floor ~±2% (D-044). Wins beyond that: see individual rows.",
"",
]
(root/"comparison/results/rsd-embench-bpw6-7.md").write_text("\n".join(lines))
print("\n".join(lines))
PY
