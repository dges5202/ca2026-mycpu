#!/usr/bin/env bash
# D-044: measure score/IPC noise from .text padding under freeze (no RTL change).
# Inserts `.skip N` in rsd-crt.s immediately after `_end` so reset/PC_GOAL stay at
# 0x1000/0x1004 while all later code (incl. bench) shifts — I$/BTB/PHT layout noise.
#
# Usage: source scripts/ooo-env.sh && scripts/rsd-run-pad-noise.sh
# Optional: PADS="0 8 16" BENCHES="Coremark" scripts/rsd-run-pad-noise.sh
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck disable=SC1091
source "$ROOT/scripts/ooo-env.sh" >/dev/null

PADS=(${PADS:-0 4 8 16 32 64})
BENCHES=(${BENCHES:-Coremark Dhrystone})
LABEL_PREFIX="${LABEL_PREFIX:-rsd-pad-noise}"
SUMMARY="$ROOT/comparison/raw/${LABEL_PREFIX}/summary.md"
mkdir -p "$ROOT/comparison/raw/${LABEL_PREFIX}"

CRT="$RSD_ROOT/Processor/Src/Verification/TestCode/rsd-crt.s"
CM_DIR="$RSD_ROOT/Processor/Src/Verification/TestCode/Coremark/Coremark"
DH_DIR="$RSD_ROOT/Processor/Src/Verification/TestCode/Dhrystone/Dhrystone"
SRC="$RSD_ROOT/Processor/Src"

cleanup_crt() {
  if [[ -f "${CRT}.bak-pad" ]]; then
    mv -f "${CRT}.bak-pad" "$CRT"
  fi
}
trap cleanup_crt EXIT

ensure_crt_backup() {
  [[ -f "${CRT}.bak-pad" ]] || cp -f "$CRT" "${CRT}.bak-pad"
}

apply_pad() {
  local bytes="$1"
  ensure_crt_backup
  cp -f "${CRT}.bak-pad" "$CRT"
  [[ "$bytes" -eq 0 ]] && return 0
  python3 - "$CRT" "$bytes" <<'PY'
import pathlib, sys
path, nbytes = pathlib.Path(sys.argv[1]), int(sys.argv[2])
text = path.read_text()
alt = "_end:\n\tj _end\n\n_call_main:"
if alt not in text:
    raise SystemExit("rsd-crt.s: expected _end / _call_main pattern not found")
insert = (
    "_end:\n"
    "\tj _end\n"
    "/* >>> CA2026_PAD_BEGIN */\n"
    f"\t.skip {nbytes}\n"
    "/* <<< CA2026_PAD_END */\n"
    "\n"
    "_call_main:"
)
path.write_text(text.replace(alt, insert, 1))
PY
}

run_coremark() {
  local pad="$1" out="$2"
  mkdir -p "$out"
  apply_pad "$pad"
  rm -f "$CM_DIR"/*.o "$CM_DIR"/code.* "$CM_DIR"/.build-config "$CM_DIR"/ee_printf.c
  cd "$SRC"
  make -C Verification/TestCode/Coremark Coremark BENCHMARK=1
  rg -n '^[_0-9a-f]+ <(_end|_init|main)>:' "$CM_DIR/code.dump" | tee "$out/addrs.txt" || true
  make bench/Coremark/run 2>&1 | tee "$out/Coremark.bench.make.log"
  cp -f "$CM_DIR/verilator.log" "$out/Coremark.verilator.log"
  cp -f "$CM_DIR/serial.out.txt" "$out/Coremark.serial.out.txt"
  cp -f "$CRT" "$out/rsd-crt.s.used"
}

run_dhrystone() {
  local pad="$1" out="$2"
  mkdir -p "$out"
  apply_pad "$pad"
  rm -f "$DH_DIR"/*.o "$DH_DIR"/code.* "$DH_DIR"/.build-config
  cd "$SRC"
  make -C Verification/TestCode/Dhrystone BENCHMARK=1 DHRYSTONE_ITERATIONS=2000
  rg -n '^[_0-9a-f]+ <(_end|_init|main)>:' "$DH_DIR/code.dump" | tee "$out/addrs.txt" || true
  make bench/Dhrystone/run 2>&1 | tee "$out/Dhrystone.bench.make.log"
  cp -f "$DH_DIR/verilator.log" "$out/Dhrystone.verilator.log"
  cp -f "$DH_DIR/serial.out.txt" "$out/Dhrystone.serial.out.txt"
  cp -f "$CRT" "$out/rsd-crt.s.used"
}

extract_row() {
  local pad="$1" bench="$2" out="$3"
  python3 - "$pad" "$bench" "$out" <<'PY'
import pathlib, re, sys
pad, bench, out = sys.argv[1], sys.argv[2], pathlib.Path(sys.argv[3])
serial = out / f"{bench}.serial.out.txt"
log = out / f"{bench}.bench.make.log"
text_s = serial.read_text(errors="ignore") if serial.exists() else ""
text_l = log.read_text(errors="ignore") if log.exists() else ""
m = re.search(
    r"RSD benchmark: iterations=(\d+) cycles=0x([0-9a-fA-F]+)(?: instret=0x([0-9a-fA-F]+))?",
    text_s,
)
cycles = int(m.group(2), 16) if m else None
instret = int(m.group(3), 16) if m and m.group(3) else None
ipc = (instret / cycles) if (instret and cycles) else None
score = None
if bench == "Coremark":
    sm = re.search(r"CoreMark/MHz:\s*([0-9.]+)", text_l)
    score = float(sm.group(1)) if sm else None
else:
    sm = re.search(r"Dhrystone DMIPS/MHz:\s*([0-9.]+)", text_l)
    score = float(sm.group(1)) if sm else None
main = ""
ap = out / "addrs.txt"
if ap.exists():
    for line in ap.read_text().splitlines():
        if "<main>:" in line:
            main = line.strip().replace("|", "/")
            break
print(
    f"| {pad} | {bench} | {score if score is not None else 'NA'} | "
    f"{ipc if ipc is not None else 'NA'} | {cycles if cycles else 'NA'} | `{main}` |"
)
PY
}

{
  echo "# Pad-noise probe (freeze, D-044)"
  echo
  echo "Method: \`.skip N\` after \`_end\` in \`rsd-crt.s\` (keeps PC_GOAL @ 0x1004)."
  echo "Pads (bytes): ${PADS[*]}"
  echo "Benches: ${BENCHES[*]}"
  echo
  echo "| Pad | Bench | Score | Fair IPC | Cycles | main addr |"
  echo "|-----|-------|-------|----------|--------|-----------|"
} >"$SUMMARY"

for pad in "${PADS[@]}"; do
  for bench in "${BENCHES[@]}"; do
    label="${LABEL_PREFIX}-p${pad}"
    out="$ROOT/comparison/raw/${label}"
    echo "=== pad=${pad} bench=${bench} -> $out ==="
    if [[ "$bench" == "Coremark" ]]; then
      run_coremark "$pad" "$out"
      extract_row "$pad" "Coremark" "$out" | tee -a "$SUMMARY"
    else
      run_dhrystone "$pad" "$out"
      extract_row "$pad" "Dhrystone" "$out" | tee -a "$SUMMARY"
    fi
  done
done

python3 - "$SUMMARY" <<'PY'
import pathlib, re, sys
p = pathlib.Path(sys.argv[1])
lines = p.read_text().splitlines()
rows = []
for line in lines:
    m = re.match(r"\| (\d+) \| (\w+) \| ([0-9.]+|NA) \| ([0-9.]+|NA) \|", line)
    if not m:
        continue
    pad, bench, score, ipc = m.group(1), m.group(2), m.group(3), m.group(4)
    if score == "NA":
        continue
    rows.append((bench, int(pad), float(score), None if ipc == "NA" else float(ipc)))

extra = ["", "## Spread vs pad=0", ""]
for bench in sorted({r[0] for r in rows}):
    base = next((r for r in rows if r[0] == bench and r[1] == 0), None)
    if not base:
        continue
    scores = [r[2] for r in rows if r[0] == bench]
    ipcs = [r[3] for r in rows if r[0] == bench and r[3] is not None]
    smin, smax = min(scores), max(scores)
    extra.append(
        f"- **{bench} score**: min={smin:.6f} max={smax:.6f} "
        f"range={(smax-smin)/base[2]*100:+.3f}% of pad0 ({base[2]:.6f})"
    )
    if ipcs and base[3] is not None:
        imin, imax = min(ipcs), max(ipcs)
        extra.append(
            f"- **{bench} fair IPC**: min={imin:.6f} max={imax:.6f} "
            f"range={(imax-imin)/base[3]*100:+.3f}% of pad0 ({base[3]:.6f})"
        )
    for r in rows:
        if r[0] != bench:
            continue
        d = (r[2] - base[2]) / base[2] * 100
        extra.append(f"  - pad={r[1]}: score Δ {d:+.3f}%" + (
            f", IPC Δ {(r[3]-base[3])/base[3]*100:+.3f}%" if r[3] is not None and base[3] else ""
        ))
p.write_text(p.read_text() + "\n".join(extra) + "\n")
print("\n".join(extra))
PY

echo "Wrote $SUMMARY"
