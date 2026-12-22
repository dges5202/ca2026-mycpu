# Vivado 2024.2 install checklist ([D-006](../decision.md), [D-069](../decision.md))

Status: **installed and verified** (2026-12-11) — `vivado -version` reports `v2024.2`, batch Tcl smoke test passes, and GUI launches via WSLg.

## Chosen artifact

| Item | Value |
|------|--------|
| Product | Vivado ML Standard **2024.2** |
| Installer | `FPGAs_AdaptiveSoCs_Unified_2024.2_1113_1122_Lin64.bin` (kept in `~/Downloads/`) |
| Download page | AMD Adaptive SoCs & FPGA Design Tools Downloads — 2024.2 |
| Target part | `xc7z020clg484-1` (Zynq-7020 / Zedboard-class) |
| Install root | `~/Xilinx` ([D-069](../decision.md)) |
| `RSD_VIVADO_ROOT` | `$HOME/Xilinx/Vivado/2024.2` |

## Install notes (WSL)

1. Installed via WSLg GUI (`Vivado` only, `Zynq-7000`, default path `$HOME/Xilinx`).
2. Post-install locale fix: `rdiArgs.sh` hard-codes `LC_ALL=en_US.UTF-8`. Generated user-space locale with `localedef -i en_US -f UTF-8 "$HOME/locale/en_US.UTF-8"` and exported `LOCPATH="$HOME/locale"` (in `~/.bashrc` and `scripts/ooo-env.sh`).
3. Verified with `vivado -version`, batch Tcl smoke test, and GUI launch.

```bash
source ~/Computer_architecture/homework/ca2026-mycpu/6-ooo/scripts/ooo-env.sh
vivado -version    # expect 2024.2
# batch smoke:
# vivado -mode batch -source scripts/vivado-smoke.tcl
```

Uncomment / confirm `RSD_VIVADO_ROOT` in  
`third_party/rsd/Processor/Tools/SetEnv/MySetEnv.sh` (already prepared).

## Host packages (pre-install)

See `scripts/install-vivado-host-deps.sh` (X11 / ncurses libs already present on this machine).

Ubuntu 24.04 has `libtinfo.so.6` only; `libtinfo5` is not in noble apt.
This machine already has a user-local copy (from Ubuntu jammy `libtinfo5_6.3-2_amd64.deb`):

- `~/.local/lib/libtinfo.so.5` → `libtinfo.so.5.9`
- `scripts/ooo-env.sh` prepends `~/.local/lib` to `LD_LIBRARY_PATH`

If Vivado still complains, see [AMD AR#76616](https://adaptivesupport.amd.com/s/article/76616) and note fixes in `PROGRESS.md`.

## Fairness rule

All three post-impl reports (RSD default, MyCPU RSD-matched, best MyCPU) must use **this** 2024.2 install — no mixing versions.
