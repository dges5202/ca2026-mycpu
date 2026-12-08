#!/usr/bin/env bash
# Run RSD CoreMark + Dhrystone benches and save logs under comparison/raw/<label>/.
# Usage: source scripts/ooo-env.sh && scripts/rsd-run-benches.sh <label>
set -euo pipefail

LABEL="${1:?label required, e.g. rsd-default or rsd-bpw3-btb-tag8}"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck disable=SC1091
source "$ROOT/scripts/ooo-env.sh" >/dev/null
OUT="$ROOT/comparison/raw/$LABEL"
mkdir -p "$OUT"
cd "$RSD_ROOT/Processor/Src"

echo "=== bench/Coremark ($LABEL) ==="
make bench/Coremark/run 2>&1 | tee "$OUT/Coremark.bench.make.log"
cp -f Verification/TestCode/Coremark/Coremark/verilator.log "$OUT/Coremark.verilator.log"
cp -f Verification/TestCode/Coremark/Coremark/serial.out.txt "$OUT/Coremark.serial.out.txt"

echo "=== bench/Dhrystone ($LABEL) ==="
make bench/Dhrystone/run 2>&1 | tee "$OUT/Dhrystone.bench.make.log"
cp -f Verification/TestCode/Dhrystone/Dhrystone/verilator.log "$OUT/Dhrystone.verilator.log"
cp -f Verification/TestCode/Dhrystone/Dhrystone/serial.out.txt "$OUT/Dhrystone.serial.out.txt"

python3 "$ROOT/scripts/rsd-extract-counters.py" \
  --name CoreMark --name Dhrystone \
  "$OUT/Coremark.verilator.log" "$OUT/Dhrystone.verilator.log" \
  | tee "$OUT/counters.md"

# Append timed scores + fair IPC from make logs / serial
{
  echo
  echo "### Timed scores (from make log)"
  rg -n "CoreMark/MHz:|Dhrystone DMIPS/MHz:|Fair IPC" "$OUT"/*.bench.make.log || true
  echo
  echo "### Fair IPC from serial (Δminstret/Δmcycle)"
  python3 - <<PY
import pathlib, re
out = pathlib.Path("$OUT")
for name in ("Coremark", "Dhrystone"):
    p = out / f"{name}.serial.out.txt"
    if not p.exists():
        continue
    m = re.search(
        r"RSD benchmark: iterations=(\d+) cycles=0x([0-9a-fA-F]+)(?: instret=0x([0-9a-fA-F]+))?",
        p.read_text(errors="ignore"),
    )
    if not m:
        print(f"{name}: (no RSD benchmark line)")
        continue
    cycles = int(m.group(2), 16)
    if m.group(3):
        instret = int(m.group(3), 16)
        print(f"{name}: IPC={instret/cycles:.6f}  (instret={instret}, cycles={cycles})")
    else:
        print(f"{name}: cycles={cycles}  (no instret; apply 0002-ca2026-bench-minstret.patch)")
PY
} | tee -a "$OUT/counters.md"

echo "Wrote $OUT"
