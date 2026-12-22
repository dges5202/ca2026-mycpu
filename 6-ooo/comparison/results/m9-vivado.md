# M9: area and timing on the xc7z020 (Vivado 2024.2)

Three designs ([D-119](../../decision.md) for the best configuration): RSD v1.2.0 as configured for the comparison (FP and Z* off, D-042),
`RsdMatched`, and `TageWidth3Alu3Slot`. All out of context on `xc7z020clg484-1`, synthesized, placed and routed, without the performance
counters (`SYNTH=1`; `RSD_DISABLE_PERFORMANCE_COUNTER`) and without the main memory, which is the test bench's model.

| | RSD | `RsdMatched` | `TageWidth3Alu3Slot` |
|---|---:|---:|---:|
| LUT (of 53,200) | 19,696 (37 %) | 33,711 (63 %) | 45,461 (85 %) |
| of which LUT RAM (of 17,400) | 4,757 | 6,471 | 9,938 |
| Flip-flops (of 106,400) | 10,898 | 12,104 | 14,525 |
| BRAM tiles (of 140) | 15.5 | 8 | 8 |
| DSP (of 220) | 4 | 4 | 4 |
| Clock target | 16 ns | 20 ns | 20 ns |
| Worst slack | +0.282 ns | -4.048 ns | -8.094 ns |
| Slowest path after routing | 15.7 ns | 24.0 ns | 28.1 ns |
| Fmax (target - slack) | 63.6 MHz | 41.6 MHz | 35.6 MHz |
| CoreMark IPC (three layouts, D-108) | 0.927 | 0.967 | 1.191 |
| IPC × Fmax (million instructions a second) | 59.0 | 40.2 | 42.4 |

- RSD met 20 ns (slack +1.884 ns, 55.2 MHz) and 16 ns. Vivado stops improving a path once the target is met, so 63.6 MHz is a lower bound for RSD.
  Ours miss 20 ns, so Vivado already worked on their paths.
- Slowest paths, about 80 % routing delay: RSD `recoveryManager` flush range to the dependence predictor; `RsdMatched` the store-queue head to the
  violation record (`violWb_pc`); `TageWidth3Alu3Slot` the ROB busy bits to the I$ replacement bits (`nru`).
- `TageWidth4Alu4Slot` (D-115) did not fit: 55,524 LUTs (104 %) after synthesis, 31.3 ns. That is why the best configuration is 3 wide (D-119).
- The IPC goal of the spec is met (CoreMark +28.5 %, Dhrystone +41.4 %, Embench geo-mean +20.2 % against RSD); in IPC × Fmax the best
  configuration is about 28 % behind RSD because of its clock.

## The flow of the spec (D-134)

The spec of 2026-12-22 fixes the cost step: a 10 ns target with default strategies (`synth.tcl`, `impl.tcl` as they are;
`rsd.tcl` for RSD), frequency 1 / (10 ns - WNS), throughput CoreMark IPC times frequency. These are the numbers of
[`results/synth.csv`](../../../results/synth.csv); the directive runs below are extra.

| | RSD | `RsdMatched` | `TageWidth3Alu3Slot` |
|---|---:|---:|---:|
| Slice LUTs | 20,425 | 34,283 | 45,124 |
| Flip-flops | 10,916 | 12,251 | 14,862 |
| Block RAM tiles | 15.5 | 8 | 8 |
| WNS at 10 ns | -3.754 ns | -11.122 ns | -11.784 ns |
| Frequency | 72.7 MHz | 47.3 MHz | 45.9 MHz |
| CoreMark IPC | 0.927 | 0.968 | 1.198 |
| Throughput (million instructions a second) | 67.4 | 45.8 | 55.0 (82 % of RSD) |

- Slowest paths, about 80 % routing delay: RSD the integer bypass to the D$ tag array write enable; both of ours an LSQ entry
  (store-queue committed bit, load-queue address) to the PRF ready bits.
- With the default strategies our clock is about 2 ns slower than with the timing directives (21.8 against 19.74 ns); RSD's
  about 0.75 ns slower (13.75 against 13.0 ns).

## After the timing work (D-122 to D-125, D-130)

The table above is the first run, with the default flow. Since then every run uses the timing directives
(`opt_design -directive ExploreWithRemap`, `place_design -directive ExtraTimingOpt`, `phys_opt_design -directive AggressiveExplore`,
`route_design -directive AggressiveExplore`) at several targets, and RSD is pushed to a target it misses, so that its Fmax is no
longer a lower bound. Place and route varies by up to 0.8 ns between runs or targets; the best run is given.

| | RSD | `TageWidth3Alu3Slot` (committed) | `TageCrossLineSlot` (2 wide, D-130) |
|---|---:|---:|---:|
| Slice LUTs after place and route | | 45,121 (85 %) | 35,693 (67 %) |
| Best clock period | 13.0 ns | 19.74 ns | 18.67 ns |
| Fmax | 76.7 MHz | 50.7 MHz | 53.6 MHz |
| CoreMark IPC (three layouts) | 0.927 | 1.198 | 1.122 |
| IPC × Fmax | 71.1 | 60.7 (85 %) | 60.1 (85 %) |

- The changes since the first run keep every cycle (D-122, D-123 C): the I$ replacement bits a cycle later, the violation's pc read
  a cycle later and its flush check from registers, the D$ miss state a cycle ahead, the LSQ entries placed independently of dispatch.
- With the IPC ratios against RSD of the first run and the clock ratio 50.7 / 76.7, IPC × Fmax of `TageWidth3Alu3Slot` is about
  85 % of RSD's on CoreMark, 93 % on Dhrystone and 79 % on the Embench geo-mean.
- Tried and not kept, as they gave no better IPC × Fmax: a load pipeline one stage deeper (D-124: 7.5 % fewer instructions a cycle on
  CoreMark, 19.4 ns), a load that answers only on a D$ hit (D-125: 20.0 ns), the branch predictor not waiting for the I$ hit (D-129:
  0.3 % fewer instructions a cycle on CoreMark, 20.2 ns).
- The 2-wide configuration ties on CoreMark but loses on the others: 20.8 % more cycles on Dhrystone, 0.6 % to 18 % more on 14 of
  the 15 Embench programs. Its slowest path is the store queue to the PRF ready bits.

### Area against RSD, module by module (synthesis, D-130)

RSD's modules are grouped to match ours. Synthesis LUTs (logic and LUT RAM), out of context.

| Part | RSD modules | RSD | `RsdMatched` | Difference |
|---|---|---:|---:|---:|
| Load/store queue | `loadQueue`, `storeQueue`, `storeCommitter`, `loadStoreUnit`, `memoryDependencyPredictor` | 1,074 | 5,705 | +4,631 |
| Reorder buffer and recovery | `activeList`, `recoveryManager` | 1,507 | 4,665 | +3,158 |
| D$ | `dCache` | 1,414 | 4,013 | +2,599 |
| Multiplier and divider | `mulDivUnit` | 582 | 2,248 | +1,666 |
| PRF and bypass | `registerFile`, `bypassNetwork`, `bypassController` | 3,444 | 4,770 | +1,326 |
| Front end to rename | `ifStage` to `rnStage`, `brPred`, `btb`, `renameLogic*`, `rmt_wat` | 2,339 | 3,640 | +1,301 |
| I$ | `iCache` | 158 | 1,432 | +1,274 |
| Issue queue, wakeup, replay | `issueQueue`, `wakeupLogic`, `scheduler`, `wakeupPipelineRegister`, `destinationRAM`, `replayQueue` | 4,335 | 4,281 | -54 |
| Everything else (pipeline stages, ALUs, CSR, dispatch) | | 5,562 | 3,005 | -2,557 |
| Core | | 20,415 | 33,759 | +13,344 |

- The LSQ is the largest difference, and it is also where the slowest paths are now (load pick, store queue to the PRF ready bits).
  Why it is five times RSD's is not yet broken down.
- Ours places its pipeline registers and ALUs in `Core` itself, so "everything else" is smaller on our side.


## How to repeat

```sh
SYNTH=1 sbt "runMain ooo.soc.EmitCoreSystem <dir>/sv <config>"
cd <dir>/imp && vivado -mode batch -source synth/synth.tcl -tclargs ../sv 20 4 impl   # "impl": small stand-in main memory
vivado -mode batch -source synth/impl.tcl -tclargs 20 4                                 # in the same directory
# RSD: synth/rsd.tcl -tclargs third_party/rsd/Processor 16 4, then impl.tcl 16 4
```

Synthesis alone (black-box memory, `synth.tcl` without `impl`) gives 270 LUTs fewer: the stand-in is about 200 flip-flops and some XORs.
