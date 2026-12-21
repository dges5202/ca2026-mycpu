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

## How to repeat

```sh
SYNTH=1 sbt "runMain ooo.soc.EmitCoreSystem <dir>/sv <config>"
cd <dir>/imp && vivado -mode batch -source synth/synth.tcl -tclargs ../sv 20 4 impl   # "impl": small stand-in main memory
vivado -mode batch -source synth/impl.tcl -tclargs 20 4                                 # in the same directory
# RSD: synth/rsd.tcl -tclargs third_party/rsd/Processor 16 4, then impl.tcl 16 4
```

Synthesis alone (black-box memory, `synth.tcl` without `impl`) gives 270 LUTs fewer: the stand-in is about 200 flip-flops and some XORs.
