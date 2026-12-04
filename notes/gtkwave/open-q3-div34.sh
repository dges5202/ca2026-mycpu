#!/usr/bin/env bash
# Open only the 34÷1 window — Zoom Full is enough, no time scrubbing.
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
WAVE="$ROOT/build/q1/q3-div34.vcd"
TCL="$ROOT/notes/gtkwave/q3-div34.tcl"
if [[ -f "$WAVE" ]]; then
  exec gtkwave "$WAVE" "$TCL"
else
  exec gtkwave "$ROOT/build/q1/q3.fst" "$TCL"
fi
