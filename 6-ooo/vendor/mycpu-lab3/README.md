# Vendored Lab 3 MyCPU pieces (T1–T4)

Snapshot of **finished** Lab 3 sources useful for the OoO term project.  
Reference only — not compiled by the root sbt project (needs Lab packages / MemPort).

## Provenance

See [`PROVENANCE.txt`](PROVENANCE.txt).

Upstream: `../ca2026-mycpu` (sibling). Do **not** edit Lab 3 blanks from here.

## Milestone assignment (M1–M6)

Full map: [`docs/07-lab3-reuse-by-milestone.md`](../../docs/07-lab3-reuse-by-milestone.md).

| Milestone | Vendor seeds |
|-----------|----------------|
| M1 | `sim/lint.vlt`, `docs/hpm-events.md` |
| M2 | T4 `pipeline/Fetch.scala`, `Hazard.scala`, `Stage.scala` as **ideas** (rewrite for 2-wide + rename) |
| M3 | `CsrFile`, `HpmEvents`, `Iss`, `CoSim2`, `RetireLog` |
| M4 | `Multiplier`, `Divider` |
| M5 | `Uart`, `Clint`, `ClintModel`, `SimCtrl` |
| M6 | HPM docs/events + co-sim helpers |

## Included

| Path | Role |
|------|------|
| `src/.../pipeline/*` | **T4** in-order pipeline (Fetch / Hazard / Stage / CPU / …) — reference for stall/flush ideas |
| `src/.../rv32im/Multiplier.scala`, `Divider.scala` | M4 |
| `src/.../csrtrap/*` | CSR / Clint / HPM |
| `src/.../common/*` | UART, SimCtrl, co-sim helpers |
| `docs/hpm-events.md`, `sim/lint.vlt` | M1 docs / waivers |

## Explicitly **not** copied

| Item | Why |
|------|-----|
| T5 `soc/*` | Not started / not required for M1 |
| Full T1–T3 `CPU.scala` tops | In-order cores; OoO rearchitects |
| Lab test / quiz machinery | Lab-only |

## T4 status at copy (2026-12-09)

Pipeline specs PASS (CoSim, Hazard, Latency, Counter, WaitStates, Stage, PreciseTrap, PipeProbes, Mutant).  
`RiscvTestsSpec` JUnit “failure” under `MUTANT=mtip-bit5` is expected (VER-04 must-fail).
