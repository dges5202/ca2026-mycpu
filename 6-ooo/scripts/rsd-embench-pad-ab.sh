#!/usr/bin/env bash
# Pad-stable Embench A/B: freeze vs BPW-6+7 at several .text pads (D-044 follow-up).
# Pads shift code via rsd-crt.s .skip after _end (PC_GOAL fixed).
# Usage: source scripts/ooo-env.sh && scripts/rsd-embench-pad-ab.sh
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck disable=SC1091
source "$ROOT/scripts/ooo-env.sh" >/dev/null

RSD="$RSD_ROOT"
SRC="$RSD/Processor/Src"
TC="$RSD/Processor/Src/Verification/TestCode"
CRT="$TC/rsd-crt.s"
P1="$ROOT/comparison/rsd-patches/0001-ca2026-freeze.patch"
P2="$ROOT/comparison/rsd-patches/0002-ca2026-bench-minstret.patch"
BPW="$ROOT/comparison/rsd-patches/experiments/BPW-6-7-fetch-ras.patch"
OUT="$ROOT/comparison/raw/rsd-embench-pad-ab"
RES="$ROOT/comparison/results/rsd-embench-pad-ab.md"
MAX_INSN="${MAX_INSN:-80000000}"
PADS=(${PADS:-0 8 16 32})
BENCHES=(${BENCHES:-slre picojpeg})

mkdir -p "$OUT"

restore_all() {
  echo "Restoring freeze+0002 and clean crt..."
  if [[ -f "${CRT}.bak-pad" ]]; then
    mv -f "${CRT}.bak-pad" "$CRT"
  else
    git -C "$RSD" checkout -- Processor/Src/Verification/TestCode/rsd-crt.s 2>/dev/null || true
  fi
  git -C "$RSD" checkout -- .
  rm -f "$SRC/FetchUnit/Tage.sv"
  git -C "$RSD" apply "$P1"
  git -C "$RSD" apply "$P2"
  (cd "$SRC" && make -j"$(nproc)") >/dev/null
}
trap restore_all EXIT

ensure_crt_bak() {
  [[ -f "${CRT}.bak-pad" ]] || cp -f "$CRT" "${CRT}.bak-pad"
}

apply_pad() {
  local bytes="$1"
  ensure_crt_bak
  cp -f "${CRT}.bak-pad" "$CRT"
  [[ "$bytes" -eq 0 ]] && return 0
  python3 - "$CRT" "$bytes" <<'PY'
import pathlib, sys
path, nbytes = pathlib.Path(sys.argv[1]), int(sys.argv[2])
text = path.read_text()
alt = "_end:\n\tj _end\n\n_call_main:"
if alt not in text:
    raise SystemExit("rsd-crt.s pattern missing")
insert = (
    "_end:\n\tj _end\n"
    "/* >>> CA2026_PAD_BEGIN */\n"
    f"\t.skip {nbytes}\n"
    "/* <<< CA2026_PAD_END */\n\n"
    "_call_main:"
)
path.write_text(text.replace(alt, insert, 1))
PY
}

ensure_freeze_rtl() {
  # Full reset to freeze+0002, then put the current pad crt back.
  local crt_tmp
  crt_tmp="$(mktemp)"
  cp -f "$CRT" "$crt_tmp"
  git -C "$RSD" checkout -- .
  rm -f "$SRC/FetchUnit/Tage.sv"
  git -C "$RSD" apply "$P1"
  git -C "$RSD" apply "$P2"
  cp -f "$crt_tmp" "$CRT"
  rm -f "$crt_tmp"
  (cd "$SRC" && make -j"$(nproc)") >/dev/null
}

apply_bpw() {
  git -C "$RSD" apply "$BPW"
  (cd "$SRC" && make -j"$(nproc)") >/dev/null
}

run_sim_only() {
  local b="$1" dest="$2"
  mkdir -p "$dest"
  cd "$SRC"
  set +e
  python3 ../Tools/TestDriver/RunTest.py --simulator=verilator -o \
    --max-test-instructions="$MAX_INSN" \
    --serial-prefix \
    "Verification/TestCode/Embench/$b" \
    >"$dest/run.log" 2>&1
  set -e
  cp -f "$TC/Embench/$b/serial.out.txt" "$dest/" 2>/dev/null || true
  cp -f "$TC/Embench/$b/verilator.log" "$dest/" 2>/dev/null || true
  python3 - "$dest" <<'PY'
import pathlib, re, sys
d = pathlib.Path(sys.argv[1])
t = (d/"serial.out.txt").read_text(errors="ignore") if (d/"serial.out.txt").exists() else ""
m = re.search(r"cycles=0x([0-9a-fA-F]+) instret=0x([0-9a-fA-F]+)", t)
ok = "OK" if "Embench verify: OK" in t else "FAIL"
if not m:
    (d/"score.txt").write_text(f"NO_SCORE verify={ok}\n")
    print("NO_SCORE", ok)
else:
    c, i = int(m.group(1),16), int(m.group(2),16)
    ipc = i/c
    (d/"score.txt").write_text(f"Fair IPC: {ipc:.6f} ({i} instret, {c} cycles) verify={ok}\n")
    print(f"IPC={ipc:.6f} {ok}")
PY
}

echo "Pads: ${PADS[*]}  Benches: ${BENCHES[*]}"

for pad in "${PADS[@]}"; do
  echo "######## PAD=$pad freeze ########"
  apply_pad "$pad"
  ensure_freeze_rtl
  for b in "${BENCHES[@]}"; do
    echo "=== pad=$pad freeze build+run $b ==="
    MAX_INSN="$MAX_INSN" "$ROOT/scripts/rsd-run-embench.sh" "$b" >/tmp/pad-ab-build-$b.log 2>&1 || true
    dest="$OUT/p${pad}-freeze/$b"
    mkdir -p "$dest"
    cp -f "$ROOT/comparison/raw/rsd-embench-run/$b/serial.out.txt" "$dest/" 2>/dev/null || true
    cp -f "$ROOT/comparison/raw/rsd-embench-run/$b/score.txt" "$dest/" 2>/dev/null || true
    rg -n '^\| ' /tmp/pad-ab-build-$b.log | tail -1 || true
  done

  echo "######## PAD=$pad BPW-6+7 ########"
  apply_bpw
  for b in "${BENCHES[@]}"; do
    echo "=== pad=$pad bpw67 sim-only $b ==="
    run_sim_only "$b" "$OUT/p${pad}-bpw67/$b"
  done
  # drop BPW before next pad (keep padded crt via bak restore+reapply)
  ensure_freeze_rtl
done

python3 - <<PY
import pathlib, re, math
root = pathlib.Path("$ROOT")
out = root / "comparison/raw/rsd-embench-pad-ab"
pads = list(map(int, "${PADS[*]}".split()))
benches = "${BENCHES[*]}".split()

def ipc(path):
    p = path / "score.txt"
    if not p.exists():
        s = path / "serial.out.txt"
        if not s.exists():
            return None
        t = s.read_text(errors="ignore")
        m = re.search(r"cycles=0x([0-9a-fA-F]+) instret=0x([0-9a-fA-F]+)", t)
        if not m:
            return None
        c,i=int(m.group(1),16),int(m.group(2),16)
        return i/c
    t = p.read_text()
    m = re.search(r"Fair IPC.*?([0-9]+\\.[0-9]+)", t)
    return float(m.group(1)) if m else None

lines = [
    "# Embench pad-stable A/B: freeze vs BPW-6+7",
    "",
    f"Pads: {pads}. Benches: {', '.join(benches)}.",
    "Method: \`.skip N\` after \`_end\` in \`rsd-crt.s\`; same pad hex for freeze and BPW-6+7.",
    "",
]
for b in benches:
    lines += [
        f"## {b}",
        "",
        "| Pad | Freeze IPC | BPW-6+7 IPC | Δ |",
        "|----:|----------:|------------:|--:|",
    ]
    deltas = []
    for pad in pads:
        a = ipc(out / f"p{pad}-freeze" / b)
        x = ipc(out / f"p{pad}-bpw67" / b)
        if a is None or x is None:
            lines.append(f"| {pad} | — | — | — |")
            continue
        d = (x-a)/a*100
        deltas.append(d)
        lines.append(f"| {pad} | {a:.6f} | {x:.6f} | {d:+.3f}% |")
    if deltas:
        lines.append("")
        lines.append(
            f"Δ range: **{min(deltas):+.2f}% … {max(deltas):+.2f}%**; "
            f"median **{sorted(deltas)[len(deltas)//2]:+.2f}%** "
            f"(noise bar ~±2%)."
        )
        stable = all(d > 2.0 for d in deltas)
        lines.append(
            "**Pad-stable win (>2% at every pad):** " + ("YES" if stable else "NO")
        )
    lines.append("")

path = root / "comparison/results/rsd-embench-pad-ab.md"
path.write_text("\n".join(lines) + "\n")
print(path.read_text())
PY
