# Verification plan

Every configuration in the sweep must pass.

## Status

The whole list ran for two configurations on 2026-12-20 (logs in [`results/tests/`](../../results/tests/), every last line is `# exit 0`):

| Check | `RsdMatched` | `TageWidth4Alu4Slot` |
|-------|--------------|----------------------|
| Verilator lint (`lint`) | clean | clean |
| ACT4 (`act4`) | 101 of 101 | 101 of 101 |
| Golden model, Dhrystone (`golden`) | 0 differences | 0 differences |
| Random programs with traps and devices (`random`) | 0 differences | 0 differences |
| Programs against rv32emu (`rv32emu`) | 18 of 18 the same | 18 of 18 the same |
| Spike co-simulation, 49 tests (`cosim`) | pass | pass |
| Unit tests (`unit`) | pass | pass |

**Not yet done:** `TageWidth3Alu3Slot`, the best configuration since D-119, and the timing cuts of D-120 to D-123 have been checked with the programs
(same cycle counts, Spike, co-simulation and unit tests) while they were made, but the whole list has not been rerun with logs in `results/tests/`. The other
configurations of [`ooo-configs.md`](../../docs/ooo-configs.md) have not been run through it either. This is part of M8 after the freeze.

## ISA / compliance

- [x] riscv-tests `rv32ui`, `rv32um` (the Spike co-simulation below runs all 40 + 8)
- [x] ACT4: 101 tests, the same number per suite as Lab 3's `mycpu-t3`. The tests are generated for [`verif/act4/mycpu-ooo`](../verif/act4/mycpu-ooo), which is `mycpu-t3` with 29 counters and 8-bit `mhpmevent` (D-116, D-133); expected values from Sail (`scripts/act4-build.sh`)
- [x] Workload outputs + MyCPU `jit` match rv32emu (`scripts/rv32emu-compare.py`: the 18 programs that run on both; `q3-minstret` prints absolute counts and is not comparable)

## Co-simulation

Ordered commit records vs golden model, up to commit width per cycle:

- PC, instruction, register write, store address/data, trap
- Against Lab 3's T3 golden model (`tools/golden`, `scripts/golden-cosim.sh`): Dhrystone, and 12 random programs with traps, interrupts and device accesses (`scripts/golden-random.py`)
- Against Spike: the 49 tests of `RiscvTestsCosimSpec`

## Directed OoO ChiselSim

- [ ] Mispredict recovery with younger in flight  
- [ ] Nested mispredictions  
- [ ] Wrong-path calls/returns  
- [x] Exception/interrupt between two commit slots (`RobSpec`, `InterruptSpec`)  
- [ ] Faulting CSR; `mret`; `wfi`  
- [x] STL forwarding partial overlap + several older stores (`LsqSpec`)
- [x] Ordering violation + recovery (`LsqSpec`, `RecoverySpec`)
- [ ] Store miss  
- [ ] Load miss + dependent chain + replay  
- [ ] Device ld/st never speculative  
- [x] `fence.i` after store to code (co-sim `own/fence_i`, `ElfRunSpec`: `jit`, ACT4 Zifencei)  

## Lint

- [x] `verilator --lint-only -Wall` on generated SV
- [x] Waivers only in [`sim/lint.vlt`](../sim/lint.vlt): 1 and 2 from Lab 3, 3 to 5 added here, each with its reason (`scripts/lint.sh`)

## Performance / analysis (not “pass/fail” but required artifacts)

- [x] Kanata logs → Konata for MyCPU and RSD  
- [x] Partition events: non-commit cycle ↔ exactly one event; identity holds (`CounterSpec`, and the harness on every run)  
- [x] Extra event counters (`mhpmevent` widened to 8 bits, 29 counters, D-116 and D-133)\
- [x] RSD counters mapped; unavailable ones n/a: [`m7-counters.md`](../comparison/results/m7-counters.md)  

## Regression command

```bash
scripts/act4-build.sh build/act4                                   # once; ACT_DIR = a copy of riscv-arch-test
scripts/verify-config.sh TageWidth3Alu3Slot build/verify/best      # everything above for one configuration
```

Logs: `results/tests/<configuration>-<test>.log` at the top of the repository; the last line is the exit code.

## Bugs that this list found in the core

All four were in every configuration. The co-simulation against Spike had passed: its tests have no such traps.

| Bug | Found by | Fix |
|---|---|---|
| A load or store where there is no memory raised no access fault | ACT4 `ExceptionsSm-00` | Checked in EX, causes 5 and 7 |
| On a trap or device refetch the ROB undid the head before the younger instructions; the rename map could then point at a freed register, and the core hung | ACT4 `InterruptsSm_wfi`, `Sm_misa` | The walk undoes the head last; `RobSpec` |
| `minstret` was off by one after a write to `mcountinhibit` | Golden model, Dhrystone | The writer is counted by the old value; `CsrFileSpec` |
| Instructions that read the result of a faulting load went round in the replay queue and blocked older ones, and the core hung | Random program 4 | Faulting instructions write their register |

Effect on the M7 results: of 19 programs on `RsdMatched` and `TageWidth4Alu4Slot`, three cycle counts changed (`sglib-combined` +0.5 % and +0.4 %, `RsdMatched` CoreMark pad 1280 -0.05 %).
The tables have the new values. The other configurations in [`ooo-configs.md`](../../docs/ooo-configs.md) were measured before the fixes.
