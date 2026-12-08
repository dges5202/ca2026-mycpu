#!/usr/bin/env bash
# Embench A/B: freeze vs BPW-6+7 on a fixed bench list (layout-stable same hex).
# Usage: source scripts/ooo-env.sh && scripts/rsd-embench-bpw67-ab.sh
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck disable=SC1091
source "$ROOT/scripts/ooo-env.sh" >/dev/null

RSD="$RSD_ROOT"
SRC="$RSD/Processor/Src"
P1="$ROOT/comparison/rsd-patches/0001-ca2026-freeze.patch"
P2="$ROOT/comparison/rsd-patches/0002-ca2026-bench-minstret.patch"
BPW="$ROOT/comparison/rsd-patches/experiments/BPW-6-7-fetch-ras.patch"
RES="$ROOT/comparison/results/rsd-embench-bpw6-7.md"
MAX_INSN="${MAX_INSN:-80000000}"

# Mix of high/low IPC + control-heavy (same binaries rebuilt only when needed;
# RTL change does not require re-hex, but we keep one hex set under Embench/).
BENCHES=(
  crc32 edn slre huffbench nettle-sha256
  nsichneu sglib-combined wikisort picojpeg
)

restore_freeze() {
  echo "Restoring freeze+0002..."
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
  # Point rsd-run-embench raw dir via symlink trick: copy results after each
  for b in "${BENCHES[@]}"; do
    echo "=== $label / $b ==="
    MAX_INSN="$MAX_INSN" "$ROOT/scripts/rsd-run-embench.sh" "$b" >/tmp/embench-$label-$b.log 2>&1 || true
    mkdir -p "$out/$b"
    src="$ROOT/comparison/raw/rsd-embench-run/$b"
    if [[ -d "$src" ]]; then
      cp -f "$src/serial.out.txt" "$src/score.txt" "$src/verilator.log" "$out/$b/" 2>/dev/null || true
      cp -f "$src/row.md" "$out/$b/" 2>/dev/null || true
    fi
    rg -n '^\| ' /tmp/embench-$label-$b.log | tail -1 || true
  done
}

echo "=== 1/2 freeze Embench A/B set ==="
run_label "ab-freeze"

echo "=== Apply BPW-6+7 ==="
git -C "$RSD" apply "$BPW"
(cd "$SRC" && make -j"$(nproc)")

echo "=== 2/2 BPW-6+7 Embench A/B set ==="
run_label "ab-bpw67"

python3 - <<PY
import math, pathlib, re
root = pathlib.Path("$ROOT")
benches = """${BENCHES[@]}""".split()

def load(label, b):
    p = root / f"comparison/raw/rsd-embench-{label}" / b / "serial.out.txt"
    if not p.exists():
        p2 = root / f"comparison/raw/rsd-embench-{label}" / b / "score.txt"
        if p2.exists():
            t = p2.read_text()
            m = re.search(r"Fair IPC.*?([0-9.]+).*?\((\d+) instret, (\d+) cycles\)", t)
            if m:
                return float(m.group(1)), int(m.group(3)), int(m.group(2))
        return None
    t = p.read_text(errors="ignore")
    m = re.search(r"cycles=0x([0-9a-fA-F]+) instret=0x([0-9a-fA-F]+)", t)
    if not m:
        return None
    c, i = int(m.group(1), 16), int(m.group(2), 16)
    return (i / c if c else float("nan"), c, i)

rows = []
for b in benches:
    a = load("ab-freeze", b)
    x = load("ab-bpw67", b)
    if not a or not x:
        rows.append((b, None, None, None))
        continue
    d = (x[0] - a[0]) / a[0] * 100
    rows.append((b, a[0], x[0], d))

ok = [(b, fa, fb, d) for b, fa, fb, d in rows if d is not None]
g_a = math.exp(sum(math.log(r[1]) for r in ok) / len(ok)) if ok else float("nan")
g_b = math.exp(sum(math.log(r[2]) for r in ok) / len(ok)) if ok else float("nan")
g_d = (g_b - g_a) / g_a * 100 if ok else float("nan")

lines = [
    "# Embench A/B: freeze vs BPW-6+7 (D-046 / D-044)",
    "",
    "Same hex per bench; only RTL changes. Soft-float not included.",
    f"Benches: {', '.join(benches)}",
    "",
    "| Bench | Freeze IPC | BPW-6+7 IPC | Δ |",
    "|-------|----------:|------------:|--:|",
]
for b, fa, fb, d in rows:
    if d is None:
        lines.append(f"| {b} | — | — | — |")
    else:
        lines.append(f"| {b} | {fa:.6f} | {fb:.6f} | {d:+.3f}% |")
lines += [
    "",
    f"**Geo-mean freeze:** {g_a:.6f}  ",
    f"**Geo-mean BPW-6+7:** {g_b:.6f}  ",
    f"**Geo-mean Δ:** {g_d:+.3f}%",
    "",
    "Compare to layout noise floor ~±2% (D-044). CM×10 under 0002 was 0%.",
    "",
]
path = root / "comparison/results/rsd-embench-bpw6-7.md"
path.write_text("\n".join(lines))
print(path.read_text())
PY
