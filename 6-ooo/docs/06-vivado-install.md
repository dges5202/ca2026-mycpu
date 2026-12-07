# Vivado 2024.2 install checklist ([D-006](../decision.md))

Status: **waiting on AMD export-control email** — installer not on disk yet.

## Chosen artifact

| Item | Value |
|------|--------|
| Product | Vivado ML Standard **2024.2** |
| Installer | `FPGAs_AdaptiveSoCs_Unified_2024.2_1113_1122_Lin64.bin` |
| Download page | AMD Adaptive SoCs & FPGA Design Tools Downloads — 2024.2 |
| Target part | `xc7z020clg484-1` (Zynq-7020 / Zedboard-class) |
| Install root | `~/.local/opt/Xilinx` |
| `RSD_VIVADO_ROOT` | `$HOME/.local/opt/Xilinx/Vivado/2024.2` |

## When the `.bin` is available

```bash
chmod +x FPGAs_AdaptiveSoCs_Unified_2024.2_1113_1122_Lin64.bin
./FPGAs_AdaptiveSoCs_Unified_2024.2_1113_1122_Lin64.bin
```

Installer choices:

1. **Vivado** only (skip full Vitis unless you later need it)
2. Devices: **Zynq-7000** only
3. Install path: `$HOME/.local/opt/Xilinx`

Then:

```bash
source ~/Computer_architecture/homework/ca2026-ooo-mycpu/scripts/ooo-env.sh
vivado -version    # expect 2024.2
# batch smoke (after install):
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
