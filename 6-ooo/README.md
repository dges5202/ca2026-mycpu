# CA2026 Term Project: OoO Superscalar MyCPU vs RSD

> **Student:** 吳東岳 (Q36141105)  
> **Course listing:** [arch2026-projects](https://hackmd.io/@sysprog/arch2026-projects) — *Rearchitecting MyCPU as an Out-of-Order Superscalar Core That Surpasses RSD in IPC*  
> **Spec (source of truth):** [HJUp6qVx7l](https://hackmd.io/@sysprog/HJUp6qVx7l)  
> **Deadline:** demonstrate / materials before **Jan 19, 2027**  
> Do not change requirements without instructor approval. Append the development log on the spec HackMD.

## Goal (one line)

Rearchitect MyCPU as an **out-of-order superscalar** core in **Chisel 7** and **surpass RSD in IPC** on the same workloads, under the same ISA, compiler, cache configuration, and memory timing (plus area/timing on Zynq-7020 per the detailed spec).

## Repo map

| Path | Role |
|------|------|
| [`AGENTS.md`](AGENTS.md) | Rules for AI collaborators (unlike Lab 3) |
| [`decision.md`](decision.md) | Log of every decision the student makes (for the dev log and defense) |
| [`PROGRESS.md`](PROGRESS.md) | Living status — update every work session |
| [`MILESTONES.md`](MILESTONES.md) | Phased plan with exit criteria |
| [`docs/`](docs/) | Requirements, architecture, verification, comparison, [toolchain](docs/05-toolchain.md), [Vivado](docs/06-vivado-install.md), [Lab3→M1–M6 map](docs/07-lab3-reuse-by-milestone.md) |
| [`docs/decisions/`](docs/decisions/) | Architecture Decision Records (ADRs) |
| [`notes/weekly/`](notes/weekly/) | Weekly log drafts → paste to HackMD |
| [`notes/learning/`](notes/learning/) | OoO / paper study notes |
| [`notes/papers/`](notes/papers/) | Reading checklist |
| [`rtl/`](rtl/) | Chisel sources (grow later; may start as sbt project) |
| [`verif/`](verif/) | Tests, co-sim, lint notes |
| [`comparison/`](comparison/) | RSD harness, IPC tables, Kanata traces |
| [`bench/`](bench/) | CoreMark / Dhrystone / Embench ports |
| [`third_party/`](third_party/) | Vendored/cloned deps (RSD, etc.) — see its README |
| [`scripts/`](scripts/) | Automation for sim, counters, tables |
| [`vendor/mycpu-lab3/`](vendor/mycpu-lab3/) | Copied finished Lab 3 T1–T3 modules (not sbt yet) |
| [`comparison/rsd-patches/`](comparison/rsd-patches/) | RSD comparison-freeze patch |
| [`.cursor/rules/`](.cursor/rules/) | Cursor project rules |

## Related trees (do not mix Lab blanks into this project)

| Path | Role |
|------|------|
| [`..`](../) | The Lab fork that holds this directory: Lab 3 MyCPU (T1–T5 in `1-`…`5-`). **Baseline reference** — keep graded blanks intact |
| [`../docs/ooo-harness.md`](../docs/ooo-harness.md), [`../docs/ooo-configs.md`](../docs/ooo-configs.md), [`../results/`](../results/) | Files the spec names, at the top of the fork |
| Bootcamp Module 5 | Building blocks already used by MyCPU |

Term-project RTL lives **here**, in `6-ooo/` of the Lab fork on branch `ooo` (D-126). The Lab tasks stay as a behavioral / peripheral reference (UART, CLINT, HPM partition ideas, ACT4, linker scripts).

## Success criteria (from spec)

1. Every configuration in the sweep passes the verification list (riscv-tests, ACT4, co-sim, OoO ChiselSim cases, workloads vs rv32emu, verilator lint).
2. Best MyCPU config has **higher IPC than RSD default** on geo-mean of each suite.
3. Report RSD-matched vs RSD per workload (win or lose) with explanation.
4. Attribution: TAGE / fetch-across-lines / width / window (and combination).
5. Vivado Zynq-7020 area + post-impl timing for RSD default, MyCPU RSD-matched, best MyCPU; throughput ≈ IPC × Fmax.

## How to work day-to-day

1. Open this directory as the Cursor workspace root when coding the term project (or keep multi-root, but prefer agents reading **this** `AGENTS.md`).
2. Start from [`PROGRESS.md`](PROGRESS.md) — what’s current, blocked, next.
3. Log every student choice in [`decision.md`](decision.md); microarch ADRs under `docs/decisions/`.
4. End session: update `PROGRESS.md` + a line in `notes/weekly/YYYY-MM-DD.md`.
5. Periodically append the polished log to the HackMD page.
6. For tools: `source scripts/ooo-env.sh` (Lab 3 + RSD `MySetEnv`).

## Status

Scaffolding only — see [`PROGRESS.md`](PROGRESS.md).
