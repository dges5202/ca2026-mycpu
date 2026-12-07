# Vendored Lab 3 MyCPU pieces (T1–T3 complete)

Snapshot of **finished** Lab 3 sources useful for the OoO term project.  
**Not** an sbt project yet — wait for ADR-0001 after T4 pipeline is done.

## Provenance

See [`PROVENANCE.txt`](PROVENANCE.txt) (Lab 3 git commit at copy time).

Upstream tree: `../ca2026-mycpu` (sibling). Do **not** edit Lab 3 blanks from here.

## Milestone assignment (M1–M6)

Full map: [`docs/07-lab3-reuse-by-milestone.md`](../../docs/07-lab3-reuse-by-milestone.md). Short form:

| Milestone | Vendor seeds |
|-----------|----------------|
| M1 | `sim/lint.vlt`, `docs/hpm-events.md` |
| M2 | (none drop-in; wait T4 refresh) |
| M3 | `CsrFile`, `HpmEvents`, `Iss`, `CoSim2`, `RetireLog` |
| M4 | `Multiplier`, `Divider` |
| M5 | `Uart`, `Clint`, `ClintModel`, `SimCtrl` |
| M6 | HPM docs/events + co-sim helpers |

## Included (reuse candidates)

| Path | Role for OoO |
|------|----------------|
| `src/.../rv32im/Multiplier.scala` | Pipelined / handshake mul (M4) |
| `src/.../rv32im/Divider.scala` | Iterative div + kill/handshake (M4) |
| `src/.../csrtrap/Clint.scala` + `ClintModel.scala` | Timer / MSWI device (non-spec at ROB head) |
| `src/.../csrtrap/CsrFile.scala` | CSR / traps / counters semantics to preserve |
| `src/.../csrtrap/HpmEvents.scala` | Partition / HPM event IDs (extend for OoO) |
| `src/.../common/Uart.scala` | UART MMIO |
| `src/.../common/SimCtrl.scala` | Sim control device |
| `src/.../common/CoSim2.scala`, `RetireLog.scala`, `Iss.scala` | Co-sim / golden helpers (adapt later) |
| `docs/hpm-events.md` | Partition identity documentation |
| `sim/lint.vlt` | Starting Verilator waivers |

## Explicitly **not** copied

| Item | Why |
|------|-----|
| T4 `pipeline/*` | Still blanks — student finishing these days |
| T5 `soc/*` | Not started |
| T1/T2/T3 full `CPU.scala` / decode / top | In-order cores; OoO will rearchitect |
| Quiz / graded note machinery | Lab-only |

## When T4/T5 finish

Re-run a selective copy (or refresh this vendor tree) for anything newly stable (e.g. late-memory fetch ideas, AXI if useful), then wire into the sbt layout from ADR-0001.
