# RSD v1.2.0 default — baseline counters (2026-12-08)

Config: freeze patch + [D-005](../../decision.md) Ubuntu GCC 13.2 + picolibc; FP/Zba/Zicond/Zicfilp off.  
Host: Verilator 5.054, `make` from `third_party/rsd/Processor/Src` after `source scripts/ooo-env.sh`.  
Raw logs: `comparison/raw/rsd-default/` (gitignored).

## Caveats

- **Timed scores** (`CoreMark/MHz`, `DMIPS/MHz`) use RSD’s `mcycle`-only serial report (`RSD_BENCHMARK=1`). Spec fair **IPC** (`Δminstret/Δmcycle` inside the timed region) is **not** in this table yet — add when M6 harness lands.
- **Whole-sim IPC** is `numCommittedRISCV_Op / elapsedCycles` from `TestMain.sv` (includes boot / I/O / teardown). Useful for RSD counter inventory, **not** the comparison success metric.

## Timed region (RSD bench harness)

| Workload | Setting | Timed cycles (`mcycle`) | Score |
|----------|---------|-------------------------|-------|
| CoreMark (RV32IM) | `ITERATIONS=1`, rev `d5fad6bd0948` | 326767 (`0x4fc6f`) | **3.060285 CoreMark/MHz** |
| Dhrystone | `DHRY_ITERS=2000` | 458051 (`0x6fd43`) | **2.485103 DMIPS/MHz** |

Commands:

```bash
source scripts/ooo-env.sh
cd "$RSD_ROOT/Processor/Src"
make test/External/Coremark/fetch test/External/Dhrystone/fetch
make bench/Coremark/run
make bench/Dhrystone/run
```

## Whole-sim HW counters (`TestMain` dump)

| Workload | commits | cycles | IPC (whole-sim) | I$ miss | D$ ld miss | D$ st miss | mem-dep miss | SLF fail | br miss | br miss@decode |
|----------|---------|--------|-----------------|---------|------------|------------|--------------|----------|---------|-----------------|
| PerformanceCounter | 898 | 5853 | 0.153426 | 347 | 33 | 36 | 0 | 0 | 16 | 112 |
| Fibonacci | 482 | 1709 | 0.282036 | 68 | 32 | 31 | 0 | 0 | 8 | 13 |
| CoreMark | 323882 | 384240 | 0.842916 | 3440 | 158 | 307 | 12 | 0 | 7160 | 4495 |
| Dhrystone | 708040 | 519999 | 1.361618 | 809 | 117 | 1377 | 0 | 0 | 2371 | 7101 |

`PerformanceCounter` CSR self-check (`mcycle`/`minstret` monotonic + ≥32 instret per nop block): **PASS**.

## Next (when useful)

1. Raise CoreMark `ITERATIONS` / `MaxTestInstructions` for a stabler score (still IPC-only for the report).
2. Emit timed-region `minstret` on both cores → fair IPC rows.
3. Embench subset under the same freeze.
