#!/usr/bin/env bash
# Fetch Embench-IoT 1.0 into third_party/embench-iot (gitignored).
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DEST="$ROOT/third_party/embench-iot"
URL="https://github.com/embench/embench-iot.git"
TAG="embench-1.0"
PIN="0466a18e4f6b47e19598d7c6ba72916d54b68f65"

if [[ -d "$DEST/.git" ]]; then
  git -C "$DEST" fetch --depth 1 origin tag "$TAG" 2>/dev/null || true
  git -C "$DEST" checkout --detach "$PIN"
else
  git clone --depth 1 --branch "$TAG" "$URL" "$DEST"
  git -C "$DEST" checkout --detach "$PIN"
fi

got="$(git -C "$DEST" rev-parse HEAD)"
[[ "$got" == "$PIN" ]] || { echo "Embench pin mismatch: $got != $PIN" >&2; exit 1; }
echo "Embench-IoT OK: $DEST @ $PIN ($TAG)"
ls "$DEST/src" | wc -l | xargs -I{} echo "benches: {}"
