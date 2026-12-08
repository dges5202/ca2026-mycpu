#!/usr/bin/env bash
# Run CoreMark with a non-default ITERATIONS count; save under comparison/raw/<label>/.
# Usage: source scripts/ooo-env.sh && scripts/rsd-run-coremark-iters.sh <label> <iters>
set -euo pipefail

LABEL="${1:?label required}"
ITERS="${2:?iterations required, e.g. 10}"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck disable=SC1091
source "$ROOT/scripts/ooo-env.sh" >/dev/null
OUT="$ROOT/comparison/raw/$LABEL"
mkdir -p "$OUT"

CM_MK="$RSD_ROOT/Processor/Src/Verification/TestCode/Coremark/Makefile"
CM_DIR="$RSD_ROOT/Processor/Src/Verification/TestCode/Coremark/Coremark"
SRC="$RSD_ROOT/Processor/Src"
MAX_INSN=$((ITERS * 700000 + 200000))

cp -f "$CM_MK" "$CM_MK.bak-iters"
cleanup() {
  mv -f "$CM_MK.bak-iters" "$CM_MK"
  rm -f "$CM_DIR"/*.o "$CM_DIR"/code.* "$CM_DIR"/.build-config "$CM_DIR"/ee_printf.c 2>/dev/null || true
}
trap cleanup EXIT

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
    raise SystemExit("unexpected Coremark Makefile; refusing to patch")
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

cd "$SRC"
echo "=== CoreMark ITERATIONS=$ITERS ($LABEL) MAX_INSN=$MAX_INSN ==="
make -C Verification/TestCode/Coremark Coremark BENCHMARK=1 COREMARK_ITERATIONS="$ITERS"

# serial.ref.txt is pinned to ITERATIONS=1 (crcfinal changes with iters).
# Run the sim via RunTest without requiring serial match; score from RSD line.
set +e
python3 ../Tools/TestDriver/RunTest.py --simulator=verilator -o \
  --max-test-instructions="$MAX_INSN" \
  Verification/TestCode/Coremark/Coremark \
  2>&1 | tee "$OUT/Coremark.bench.make.log"
set -e

cp -f "$CM_DIR/verilator.log" "$OUT/Coremark.verilator.log"
cp -f "$CM_DIR/serial.out.txt" "$OUT/Coremark.serial.out.txt"

# Validate CoreMark itself reported success and extract mcycle score.
if ! rg -q "Correct operation validated" "$OUT/Coremark.serial.out.txt"; then
  echo "CoreMark CRC validation failed" >&2
  exit 1
fi
python3 - "$OUT" "$ITERS" <<'PY'
import pathlib, re, sys
out, iters = pathlib.Path(sys.argv[1]), int(sys.argv[2])
serial = (out / "Coremark.serial.out.txt").read_text()
m = re.search(
    r"RSD benchmark: iterations=(\d+) cycles=0x([0-9a-fA-F]+)(?: instret=0x([0-9a-fA-F]+))?",
    serial,
)
if not m:
    raise SystemExit("missing RSD benchmark line")
got_iters, cycles = int(m.group(1)), int(m.group(2), 16)
instret = int(m.group(3), 16) if m.group(3) else None
if got_iters != iters:
    raise SystemExit(f"iteration mismatch: built {iters}, reported {got_iters}")
score = iters * 1e6 / cycles
lines = [
    f"CoreMark/MHz: {score:.6f} ({iters} iterations, {cycles} cycles; simulation estimate)"
]
if instret is not None:
    lines.append(
        f"Fair IPC (Δminstret/Δmcycle): {instret/cycles:.6f} ({instret} instret, {cycles} cycles)"
    )
text = "\n".join(lines) + "\n"
print(text, end="")
(out / "Coremark.bench.make.log").write_text(
    (out / "Coremark.bench.make.log").read_text() + "\n" + text
)
(out / "score.txt").write_text(text)
PY

{
  python3 "$ROOT/scripts/rsd-extract-counters.py" \
    --name "CoreMark-iters$ITERS" \
    "$OUT/Coremark.verilator.log"
  echo
  echo "### Timed scores"
  cat "$OUT/score.txt"
} | tee "$OUT/counters.md"

echo "Wrote $OUT"
