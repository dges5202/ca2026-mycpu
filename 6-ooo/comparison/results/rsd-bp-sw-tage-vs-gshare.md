# Software gshare vs TinyTAGE (4 Kbit) on RSD BP-update branch stream

Trace: `+BRTRACE` from IntegerRegisterWriteStage when `brResult.valid && isCondBr`
(same stream that trains Gshare / TinyTAGE RTL).

CoreMark iterations: 10. Models: `scripts/rsd-bp-sw-models.py`.
**MPKI here = mispredicts per 1000 conditional branches in the update stream** (not per 1k retired insn).

| Bench | Branches | gshare MPKI | TinyTAGE MPKI | Δ (TAGE−gshare) |
|-------|--------:|------------:|--------------:|----------------:|
| coremark-x10 | 548853 | 164.148 | 79.298 | -84.850 |
| dhrystone | 117584 | 19.229 | 16.014 | -3.215 |

## Takeaway

- Software TinyTAGE **beats** gshare on both benches (CM×10 by a large margin).
- Therefore the RTL TinyTAGE IPC loss (D-041 −7.55%, D-045 CM×10 **−15.3%**) is **very likely an implementation bug**, not “4 Kbit is too small”.
- Next for BPW-8: debug / rewrite RTL Tage.sv against this software model (same indices, allocate, u-bit); do not drop TAGE from MyCPU roadmap solely on D-041/D-045 numbers.

