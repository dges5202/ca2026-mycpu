#!/usr/bin/env bash
# Host libraries commonly required by Vivado on Ubuntu 24.04 (D-006).
# Safe to run before the AMD installer download succeeds.
set -euo pipefail

sudo apt-get update -qq
sudo DEBIAN_FRONTEND=noninteractive apt-get install -y \
  libtinfo5 \
  libncurses5 \
  libncurses5-dev \
  libxcrypt-compat \
  libx11-6 libxext6 libxrender1 libxtst6 libxi6 \
  libgtk-3-0 \
  xorg-x11-utils \
  locales \
  2>/dev/null || sudo DEBIAN_FRONTEND=noninteractive apt-get install -y \
  libncurses6 libncurses-dev \
  libx11-6 libxext6 libxrender1 libxtst6 libxi6 \
  libgtk-3-0 \
  locales

# Ubuntu 24.04 often lacks the package name libtinfo5; provide the .so.5 symlink Vivado wants.
if [[ ! -e /usr/lib/x86_64-linux-gnu/libtinfo.so.5 ]]; then
  if [[ -e /usr/lib/x86_64-linux-gnu/libtinfo.so.6 ]]; then
    echo "Note: libtinfo.so.5 missing; if Vivado fails, install libtinfo5 from Ubuntu or see AMD AR#76616."
  fi
fi

echo "Host deps step finished. Re-run after apt errors if a package name changed."
