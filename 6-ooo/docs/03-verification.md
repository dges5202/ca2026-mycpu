# Verification plan

Every configuration in the sweep must pass.

## ISA / compliance

- [ ] riscv-tests `rv32ui`, `rv32um`
- [ ] ACT4 with expected count for `mycpu-t3` configuration
- [ ] Workload outputs + MyCPU `jit` match rv32emu

## Co-simulation

Ordered commit records vs golden model, up to commit width per cycle:

- PC, instruction, register write, store address/data, trap

## Directed OoO ChiselSim

- [ ] Mispredict recovery with younger in flight  
- [ ] Nested mispredictions  
- [ ] Wrong-path calls/returns  
- [x] Exception/interrupt between two commit slots (`RobSpec`, `InterruptSpec`)  
- [ ] Faulting CSR; `mret`; `wfi`  
- [ ] STL forwarding partial overlap + several older stores  
- [ ] Ordering violation + recovery  
- [ ] Store miss  
- [ ] Load miss + dependent chain + replay  
- [ ] Device ld/st never speculative  
- [x] `fence.i` after store to code (co-sim `own/fence_i`, `ElfRunSpec`: `jit`, ACT4 Zifencei)  

## Lint

- [ ] `verilator --lint-only -Wall` on generated SV  
- [ ] Waivers only in agreed `sim/lint.vlt` (track diffs). Not created yet: start from Lab 3 `../ca2026-mycpu/sim/lint.vlt` when RTL exists, and record every added waiver

## Performance / analysis (not “pass/fail” but required artifacts)

- [ ] Kanata logs → Konata for MyCPU and RSD  
- [x] Partition events: non-commit cycle ↔ exactly one event; identity holds (`CounterSpec`, and the harness on every run)  
- [x] Extra event counters (`mhpmevent` widened to 5 bits, 29 counters, D-116)  
- [x] RSD counters mapped; unavailable ones n/a: [`m7-counters.md`](../comparison/results/m7-counters.md)  

## Regression command (fill when scripts exist)

```bash
# scripts/regress.sh   # TBD
```
