#!/usr/bin/env bash
# Dump RSD BP-update branch stream (+BRTRACE) for CoreMark×N and Dhrystone,
# then run software gshare vs TinyTAGE models.
# Usage: source scripts/ooo-env.sh && scripts/rsd-run-brtrace.sh [cm_iters]
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck disable=SC1091
source "$ROOT/scripts/ooo-env.sh" >/dev/null

ITERS="${1:-10}"
RSD="$RSD_ROOT"
SRC="$RSD/Processor/Src"
P1="$ROOT/comparison/rsd-patches/0001-ca2026-freeze.patch"
P2="$ROOT/comparison/rsd-patches/0002-ca2026-bench-minstret.patch"
BRT="$ROOT/comparison/rsd-patches/experiments/BRTRACE-dump.patch"
OUT="$ROOT/comparison/raw/rsd-brtrace"
MAX_CM=$((ITERS * 700000 + 200000))
MAX_DH=80000000
CM_MK="$SRC/Verification/TestCode/Coremark/Makefile"
CM_DIR="$SRC/Verification/TestCode/Coremark/Coremark"

mkdir -p "$OUT"

restore() {
  echo "Restoring freeze+0002..."
  if [[ -f "${CM_MK}.bak-brtrace" ]]; then
    mv -f "${CM_MK}.bak-brtrace" "$CM_MK"
  fi
  git -C "$RSD" checkout -- .
  rm -f "$SRC/FetchUnit/Tage.sv"
  git -C "$RSD" apply "$P1"
  git -C "$RSD" apply "$P2"
  (cd "$SRC" && make -j"$(nproc)") >/dev/null || true
}
trap restore EXIT

echo "=== apply freeze + 0002 + BRTRACE; rebuild ==="
git -C "$RSD" checkout -- .
rm -f "$SRC/FetchUnit/Tage.sv"
git -C "$RSD" apply "$P1"
git -C "$RSD" apply "$P2"
git -C "$RSD" apply "$BRT"
(cd "$SRC" && make -j"$(nproc)")

# Patch CoreMark Makefile for ITERATIONS (same trick as rsd-run-coremark-iters.sh)
cp -f "$CM_MK" "${CM_MK}.bak-brtrace"
python3 - "$CM_MK" <<'PY'
import pathlib, sys
p = pathlib.Path(sys.argv[1])
text = p.read_text()
old = "XCFLAGS = -I.. -I../External -DITERATIONS=1 -DRSD_BENCHMARK=$(BENCHMARK)"
new = (
    "COREMARK_ITERATIONS ?= 1\n"
    "XCFLAGS = -I.. -I../External -DITERATIONS=$(COREMARK_ITERATIONS) -DRSD_BENCHMARK=$(BENCHMARK)"
)
if old not in text:
    raise SystemExit("unexpected Coremark Makefile")
text = text.replace(old, new, 1)
text = text.replace(
    'test "$$(cat $@)" != "$(BENCHMARK)"',
    'test "$$(cat $@)" != "$(BENCHMARK) $(COREMARK_ITERATIONS)"',
    1,
)
text = text.replace(
    "printf '%s\\n' \"$(BENCHMARK)\" > $@",
    "printf '%s\\n' \"$(BENCHMARK) $(COREMARK_ITERATIONS)\" > $@",
    1,
)
p.write_text(text)
PY
rm -f "$CM_DIR"/*.o "$CM_DIR"/code.* "$CM_DIR"/.build-config "$CM_DIR"/ee_printf.c
(cd "$SRC" && make -C Verification/TestCode/Coremark Coremark BENCHMARK=1 COREMARK_ITERATIONS="$ITERS")

run_one() {
  local label="$1" testcode="$2" maxinsn="$3"
  local dest="$OUT/$label"
  mkdir -p "$dest"
  local trace="$dest/brtrace.txt"
  rm -f "$trace"
  echo "=== sim $label ==="
  cd "$SRC"
  set +e
  ../Project/Verilator/obj_dir/VTestMain \
    "+TEST_CODE=$testcode" \
    "+MAX_TEST_INSTRUCTIONS=$maxinsn" \
    "+MAX_NO_COMMIT_CYCLES=2000" \
    "+MAX_TEST_CYCLES=0" \
    "+ENABLE_PC_GOAL=1" \
    "+BRTRACE=$trace" \
    >"$dest/run.log" 2>&1
  local rc=$?
  set -e
  # Also copy serial if present
  cp -f "$testcode/serial.out.txt" "$dest/" 2>/dev/null || true
  echo "rc=$rc lines=$(wc -l <"$trace" 2>/dev/null || echo 0)"
  python3 "$ROOT/scripts/rsd-bp-sw-models.py" "$trace" | tee "$dest/sw-models.txt"
}

run_one "coremark-x${ITERS}" "Verification/TestCode/Coremark/Coremark" "$MAX_CM"

DH="Verification/TestCode/Dhrystone/Dhrystone"
if [[ ! -f "$SRC/$DH/code.hex" ]]; then
  (cd "$SRC" && make -C Verification/TestCode/Dhrystone Dhrystone)
fi
run_one "dhrystone" "$DH" "$MAX_DH"

python3 - <<PY
import pathlib, re
root = pathlib.Path("$ROOT")
out = root / "comparison/raw/rsd-brtrace"
iters = "$ITERS"
labels = [f"coremark-x{iters}", "dhrystone"]
lines = [
    "# Software gshare vs TinyTAGE (4 Kbit) on RSD BP-update branch stream",
    "",
    "Trace: \`+BRTRACE\` from IntegerRegisterWriteStage when \`brResult.valid && isCondBr\`",
    "(same stream that trains Gshare / TinyTAGE RTL).",
    "",
    f"CoreMark iterations: {iters}. Models: \`scripts/rsd-bp-sw-models.py\`.",
    "",
    "| Bench | Branches | gshare MPKI | TinyTAGE MPKI | Δ (TAGE−gshare) |",
    "|-------|--------:|------------:|--------------:|----------------:|",
]
verdicts = []
for label in labels:
    p = out / label / "sw-models.txt"
    if not p.exists():
        lines.append(f"| {label} | — | — | — | — |")
        continue
    t = p.read_text()
    n = re.search(r"branches=(\d+)", t)
    g = re.search(r"gshare MPKI=([0-9.]+)", t)
    tg = re.search(r"tage\s+MPKI=([0-9.]+)", t)
    d = re.search(r"Δ=([+-]?[0-9.]+)", t)
    v = "TAGE better" if "software TAGE beats" in t else "gshare better/tie"
    verdicts.append(v)
    lines.append(
        f"| {label} | {n.group(1) if n else '—'} | "
        f"{g.group(1) if g else '—'} | {tg.group(1) if tg else '—'} | "
        f"{d.group(1) if d else '—'} |"
    )
lines += ["", "## Takeaway", ""]
if any(v == "TAGE better" for v in verdicts):
    lines.append(
        "- Software TinyTAGE **beats** gshare on at least one bench → "
        "RTL TinyTAGE loss (D-041/D-045) is more likely an **implementation bug**."
    )
else:
    lines.append(
        "- Software TinyTAGE also **loses or ties** vs gshare → "
        "4 Kbit TinyTAGE budget/design is a plausible limit (RTL bug still possible)."
    )
lines.append("- RTL reference: D-041 CM −7.55%; D-045 CM×10 **−15.3%**.")
lines.append("")
path = root / "comparison/results/rsd-bp-sw-tage-vs-gshare.md"
path.write_text("\n".join(lines) + "\n")
print(path.read_text())
PY
