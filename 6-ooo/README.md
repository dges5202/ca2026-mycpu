# An out-of-order superscalar MyCPU that surpasses RSD in IPC

Term project of CA2026 (student: 吳東岳, `dges5202`, individual). This directory, `6-ooo/` of the MyCPU fork, holds a parameterized
out-of-order core in Chisel 7 (RV32IM + Zicsr / Zicntr / Zihpm / Zifencei) and everything needed to compare it with
[RSD](https://github.com/rsd-devel/rsd) v1.2.0 under the same ISA, compiler, caches and memory timing.

- Course listing: <https://hackmd.io/@sysprog/arch2026-projects>; detailed spec: <https://hackmd.io/@sysprog/HJUp6qVx7l>
- **Development log (the running record, read this first): <https://hackmd.io/@dges5202/arch2026-term-project>**; its source is
  [`notes/hackmd/arch2026-term-project.md`](notes/hackmd/arch2026-term-project.md).
- Deadline: materials and demonstration before 2027-01-19.

## Where the results are

| Question | Answer | Where |
|----------|--------|-------|
| Does the core match RSD when it is built like RSD (`RsdMatched`)? | Yes: Dhrystone +3.3 %, CoreMark +4.0 %, Embench geo-mean +4.7 % (13 programs) | log section 4, [`comparison/results/ipc.csv`](comparison/results/ipc.csv) |
| Does a better configuration beat RSD in IPC? | Yes: with `TageWidth3Alu3Slot` CoreMark +28.5 %, Dhrystone +41.4 %, Embench geo-mean +20.2 % | [`../docs/ooo-configs.md`](../docs/ooo-configs.md), [`comparison/results/`](comparison/results/README.md) |
| What gives the gain? | TAGE the most; width helps only on top of it; a larger window hurts CoreMark | [`comparison/results/m7-attribution.md`](comparison/results/m7-attribution.md) |
| What does it cost on the xc7z020? | 45,461 LUTs (85 %); the clock is slower than RSD's, so IPC × Fmax is behind: about 85 % of RSD's after the timing cuts of D-120 to D-123 | [`comparison/results/m9-vivado.md`](comparison/results/m9-vivado.md), log section 6 and the entry of 2026-12-22 |
| Is it correct? | Spike co-simulation, ACT4 (101 tests), golden model, rv32emu, lint: all passed for `RsdMatched` and `TageWidth4Alu4Slot`; the best configuration is still to be rerun | [`docs/03-verification.md`](docs/03-verification.md), [`../results/tests/`](../results/tests/) |

The numbers above were copied from those files on 2026-12-22; the files and the log are the source.

## How the work is organized

- **Files the spec names**, at the top of the fork: [`../docs/ooo-harness.md`](../docs/ooo-harness.md) (how both cores are run and measured),
  [`../docs/ooo-configs.md`](../docs/ooo-configs.md) (every configuration and the choice of the best one),
  [`../results/`](../results/) (`toolchain.txt`, `tests/` logs).
- [`MILESTONES.md`](MILESTONES.md): M0 to M10 with exit criteria. [`decision.md`](decision.md): every decision the student made, with the
  options that were considered and who proposed them. [`docs/decisions/`](docs/decisions/): architecture decision records.
- **AI use.** The RTL, tests and scripts were written with AI coding agents (Cursor and Claude Code) under the student's decisions.
  Each commit that an agent helped with keeps its `Co-authored-by` line; `decision.md` records who proposed and who decided; the rules the
  agents follow are in [`AGENTS.md`](AGENTS.md); [`notes/weekly/`](notes/weekly/) holds the disclosure notes.
- **History.** The project began in a repository of its own and moved here on 2026-12-22 (D-126, [ADR-0010](docs/decisions/ADR-0010-fork-layout.md)).
  Every commit was replayed with a message in the fork's style that names the original commit and quotes its message.

## Map of this directory

| Path | Holds |
|------|-------|
| `src/main/scala/ooo/` | The core: `frontend/`, `rename/`, `exec/`, `mem/`, `commit/`, `csr/`, `dev/`, `config/` (`CoreConfig`: every size is a parameter), `Core.scala` |
| `src/test/scala/ooo/` | Unit and system tests (ChiselSim), the Spike co-simulation, program runs |
| `sim/`, `tools/golden/` | Verilator C++ harness for fast IPC runs; the golden model |
| `verif/` | Test programs, ACT4 setup for this core, probes |
| `bench/` | CoreMark, Dhrystone and Embench ports for both cores; [`bench/embench.md`](bench/embench.md) |
| `comparison/` | RSD patches, result tables ([index](comparison/results/README.md)), Kanata samples |
| `synth/` | Vivado scripts for area and timing |
| `scripts/` | Build, run, compare and report scripts ([`scripts/README.md`](scripts/README.md)) |
| `third_party/` | RSD, Embench-IoT, Spike, Konata (clones, not in git; [`third_party/README.md`](third_party/README.md)) |
| `vendor/mycpu-lab3/` | Copies of finished Lab 3 modules that the core reuses |
| `docs/` | Design: [`01-architecture`](docs/01-architecture.md), [`02-rsd-matched-params`](docs/02-rsd-matched-params.md), [`08-branch-prediction`](docs/08-branch-prediction.md), [`09-module-spec`](docs/09-module-spec.md), [`10-ideas`](docs/10-ideas.md). Method: [`03-verification`](docs/03-verification.md), [`04-comparison`](docs/04-comparison.md), [`05-toolchain`](docs/05-toolchain.md), [`06-vivado-install`](docs/06-vivado-install.md) |

## Build and run

```bash
source scripts/ooo-env.sh                 # JDK, Verilator, RISC-V toolchain, RSD paths (WSL, see docs/05-toolchain.md)
sbt compile "testOnly ooo.ElaborateSpec"  # elaborate the configurations
scripts/build-bench-sim.sh                # fast C++ harness; then scripts/run-bench-sim.py <program.elf>
scripts/verify-config.sh TageWidth3Alu3Slot build/verify/best   # the whole verification list for one configuration
```

The commands for the comparison with RSD are in [`../docs/ooo-harness.md`](../docs/ooo-harness.md).

The Lab 3 tasks in `../1-single-cycle` to `../5-soc` are the course's graded work and are not touched by this project.
