# Third-party dependencies

## RSD (required)

- Upstream: https://github.com/rsd-devel/rsd
- **Pin:** tag `v1.2.0` (commit `3ac575a1b997d826173ef9e7c890a5a1a1a94f32`)
- **Local path:** `third_party/rsd/` (gitignored clone)
- Decisions: [D-005](../decision.md) Ubuntu GCC + picolibc for both cores; [D-003](../decision.md) manual WSL

### Clone

```bash
cd third_party
git clone --branch v1.2.0 --depth 1 https://github.com/rsd-devel/rsd.git rsd
git -C rsd rev-parse --short HEAD   # expect 3ac575a
```

### Host packages (once)

```bash
sudo apt install gcc-riscv64-unknown-elf binutils-riscv64-unknown-elf picolibc-riscv64-unknown-elf
# Verified: gcc 13.2.0-11ubuntu1+12, picolibc 1.8.6-2
```

### Environment

```bash
source ../scripts/ooo-env.sh
# MySetEnv.sh (gitignored) must set:
#   RSD_GCC_PATH=/usr/bin
#   RSD_GCC_PREFIX=riscv64-unknown-elf-
#   RSD_VERILATOR_BIN=$HOME/.local/opt/verilator/bin/verilator
```

### Local MicroArch.toml edits (comparison freeze)

Same changes are saved as
[`../comparison/rsd-patches/0001-ca2026-freeze.patch`](../comparison/rsd-patches/0001-ca2026-freeze.patch)
(apply after a fresh clone — see that README).

- `enable_fp_pipe = false`
- `enable_zba = false`
- `enable_zicond = false`
- `enable_zicfilp = false`

`make` regenerates `MicroArch.inc.mk`. Ubuntu GCC 13 cannot assemble `lpad` / `zicfilp`; with zicfilp off, LandingPad is excluded from level-1.

### Smoke commands (verified 2026-12-08)

```bash
cd third_party/rsd
source ../../scripts/ooo-env.sh
make -j16
make test/level-1/run
# expect: ==== Test Successful (test/level-1/run) ====
make sim/kanata TEST_CODE=Verification/TestCode/C/Fibonacci
# expect: Processor/Src/Kanata.log
```

## Embench-IoT (M6 suite; harness only for now)

- Upstream: https://github.com/embench/embench-iot
- **Pin:** tag `embench-1.0` (`0466a18e4f6b47e19598d7c6ba72916d54b68f65`)
- **Local path:** `third_party/embench-iot/` (gitignored)
- Fit / exclusion notes: [`../bench/embench.md`](../bench/embench.md)

```bash
scripts/fetch-embench.sh
# or: git clone --branch embench-1.0 --depth 1 … then checkout 0466a18
```

## Other

| Dep | Pin | Purpose | Status |
|-----|-----|---------|--------|
| CoreMark | `d5fad6bd0948` | IPC workload | fetched; `bench/Coremark/run` OK → `comparison/results/` |
| Dhrystone | RSD External pin | DMIPS/MHz + later IPC | fetched; `bench/Dhrystone/run` OK |
| Embench-IoT | `embench-1.0` @ `0466a18` | suite | size probe OK (15 int); timed TBD |
| Konata | v1.2.0 release zip | Kanata viewer | in `konata/` (git-ignored); `docs/05-toolchain.md` 7.2 |

Lab MyCPU is the repository that holds `6-ooo/` (`../..` from here), not under `third_party/`.
