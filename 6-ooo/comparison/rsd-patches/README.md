# RSD local patches

## `0001-ca2026-freeze.patch`

CA2026 comparison freeze on RSD v1.2.0:

1. Turn off FP / Zba / Zicond / Zicfilp (HackMD method + Ubuntu GCC 13 without `zicfilp` asm).
2. **D-042:** `MEM_LATENCY_SIM_LATENCY_FLUCTUATION_RANGE = 1` (fixed mem delay; was 10).

### Apply after a fresh clone

```bash
cd third_party
git clone --branch v1.2.0 --depth 1 https://github.com/rsd-devel/rsd.git rsd
cd rsd
git apply ../../comparison/rsd-patches/0001-ca2026-freeze.patch
# regenerates generated files via make:
source ../../scripts/ooo-env.sh
make -j16
make test/level-1/run
```

### Regenerate

```bash
cd third_party/rsd
git diff -- Processor/Config/MicroArch.toml \
  Processor/Src/Config/MicroArchMacros.svh \
  Processor/Src/Makefiles/MicroArch.inc.mk \
  Processor/Src/Memory/MemoryTypes.sv \
  > ../../comparison/rsd-patches/0001-ca2026-freeze.patch
```

## `0002-ca2026-bench-minstret.patch`

CA2026 fair IPC ([D-043](../../decision.md)): CoreMark / Dhrystone ports also read `minstret`
in the timed region; serial reports `instret=0x…`; `RunTest.py` prints
`Fair IPC (Δminstret/Δmcycle)`.

Apply **on top of** `0001-ca2026-freeze.patch`. Counters remain 32-bit (RSD); enough for
current Verilator benches. MyCPU should use the spec’s 64-bit high/low/high protocol.
