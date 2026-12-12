# Vendored Lab 3 MyCPU pieces (T1–T5)

Snapshot of **finished** Lab 3 sources useful for the OoO term project.  
Reference only — not compiled by the root sbt project (needs Lab packages / `riscv.MemPort`).

Compiling OoO seeds from this tree (D-076):
- [`ooo.common.MemMap`](../../src/main/scala/ooo/common/MemMap.scala) — address map
- [`ooo.soc.Axi4Lite`](../../src/main/scala/ooo/soc/Axi4Lite.scala) — AXI4-Lite bundles

## Provenance

See [`PROVENANCE.txt`](PROVENANCE.txt).

Upstream: `../ca2026-mycpu` (sibling). Do **not** edit Lab 3 blanks from here.

## Milestone assignment (M1–M6)

Full map: [`docs/07-lab3-reuse-by-milestone.md`](../../docs/07-lab3-reuse-by-milestone.md).

| Milestone | Vendor seeds |
|-----------|----------------|
| M1 | `sim/lint.vlt`, `docs/hpm-events.md` |
| M2 | T4 `pipeline/*` as **ideas** |
| M3 | `CsrFile`, `HpmEvents`, `Iss`, `CoSim2`, `RetireLog` |
| M4 | `Multiplier`, `Divider` (OoO already has MulUnit/Divider) |
| M5 | **T5** `soc/*` (AXI, Xbar, Ram/Rom, MemPortSlave, Soc), `Uart`, `Clint`, `SimCtrl`, `MemMap` |
| M6 | HPM docs/events + co-sim helpers |

## Included

| Path | Role |
|------|------|
| `src/.../soc/*` | **T5** AXI4-Lite bus + Soc top (reference; Lab MemPort) |
| `src/.../pipeline/*` | **T4** in-order pipeline |
| `src/.../rv32im/*` | Mul/Div seeds |
| `src/.../csrtrap/*` | CSR / Clint / HPM |
| `src/.../common/*` | UART, SimCtrl, MemMap (`Sim.scala`), co-sim helpers |
| `docs/t5-soc-README.md` | Lab T5 README copy |
| `docs/hpm-events.md`, `sim/lint.vlt` | M1 docs / waivers |

## Explicitly **not** copied into sbt yet

| Item | Why |
|------|-----|
| Full `Soc.scala` wiring into OoO `Core` | Still IdealDMem; M5 work |
| VGA / Phone | Optional demo; not needed for RSD-matched IPC |
| Lab test / quiz machinery | Lab-only |

## T5 status at copy (2026-12-13)

Student: full T5 verify PASS under `build/t5-verify/`. See PROVENANCE.
