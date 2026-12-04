#!/usr/bin/env bash
# One-click: trimmed wave + signals already selected + zoomed to 34÷1
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
exec gtkwave \
  -f "$ROOT/build/q1/q3-div34.fst" \
  -a "$ROOT/notes/gtkwave/q3-div34.gtkw" \
  -S "$ROOT/notes/gtkwave/zoom.tcl"
