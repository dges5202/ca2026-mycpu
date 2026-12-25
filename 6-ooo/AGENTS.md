# Notes for AI Coding Assistants — Term Project (OoO MyCPU)

This directory is the **CA2026 term project**, not Lab 3.  
Spec: https://hackmd.io/@sysprog/HJUp6qVx7l  
Student owns the design, trade-offs, defense, and HackMD development log.

> **Every working day, update the HackMD development log (see the section below) and `PROGRESS.md`. Nobody will remind you.**
> At the start of a session run `scripts/hackmd-push.py --check` and read the date of the last entry; before the session ends, append and push.
> The same rule is in `CLAUDE.md` of the workspace root and in a Cursor rule, so that every tool sees it.

## How this differs from `ca2026-mycpu` Lab 3

| Lab 3 | This project |
|-------|----------------|
| Do **not** fill `?` blanks / find-the-bug | You **may** help implement RTL, tests, harnesses |
| Recording / defense: no AI | AI collaboration allowed as **support** |
| Small scoped exercises | Large parameterized OoO core + RSD comparison |

Course AI policy: https://hackmd.io/@sysprog/arch2026-ai-guidelines  
AI may assist; the student’s contribution must remain central; disclose tool use.

## Where this lives (D-126, ADR-0010)

- This directory is `6-ooo/` of the student's Lab fork (`ca2026-mycpu`), branch `ooo`. Work and commit only here. The old standalone repository `ca2026-ooo-mycpu` is frozen: never commit to it.
- The files the spec names sit at the top of the fork: [`../docs/ooo-harness.md`](../docs/ooo-harness.md), [`../docs/ooo-configs.md`](../docs/ooo-configs.md), [`../results/`](../results/) (`toolchain.txt`, `tests/`). Everything else stays in `6-ooo/`.
- The fork's own [`../AGENTS.md`](../AGENTS.md) still governs `1-`…`5-` and the quizzes: never write graded blanks or quiz answers there.
- Commits go through the fork's hooks ([`../CONTRIBUTING.md`](../CONTRIBUTING.md), "Git Commit Style"): subject at most 50 characters, imperative, capitalized, no final period, no `type:` prefix, no parentheses, and spell-checked, so keep names such as RSD, TAGE, LSQ, CoreMark and D-numbers in the body; body wrapped at 72 columns, no Chinese. The hook adds the `Change-Id` that continues the hash chain. Write the message to a file and use `git commit -F <file>`: the hook cannot ask for confirmation without a terminal.
- Keep the history linear, never rewrite a commit that was pushed, and never push without the student.
- Some files stay local and out of git (D-127): `PROGRESS.md`, `docs/00-requirements.md`, `docs/07-implementation-outline.md`, `docs/07-lab3-reuse-by-milestone.md`, `docs/papers.md`, `notes/learning/baseline-mycpu.md`, `.cursor/rules/ooo-mycpu.mdc`, `notes/hackmd/state.json`. Keep using and updating them, but never `git add -f` them and never link to them from a file in git. Everything else in git becomes public when the branch is pushed, and must be in English (D-127: the Chinese design notes are to be translated).

## Decision log (required)

Every decision the student makes goes into [`decision.md`](decision.md), in the same turn it is made.

- A decision is any choice between options that the student states: tools and versions, layout,
  microarchitecture, parameters, verification scope, comparison method, what to drop or defer.
  When unsure whether something counts, record it.
- Append a new `D-NNN` entry using the template in `decision.md`. Never edit or delete an old
  entry; a changed decision gets a new entry, and the old one is marked `Superseded by D-NNN`.
- Write what the student decided and their reason, quoting their words where possible. List the
  options you proposed as options; do not present your recommendation as the student's reason.
  If no reason was given, write "not stated". Never invent a decision the student did not make.
- If a task needs a choice that `decision.md` does not cover, stop and ask the student; do not
  pick one silently.
- Microarchitecture decisions also get an ADR in `docs/decisions/`, linked from the entry.
- Read `decision.md` before large changes, together with `PROGRESS.md`.

## HackMD development log (required, at least 5 updates a week until 2027-01-19)

The course reads the student's HackMD note, not this repo: https://hackmd.io/@dges5202/arch2026-term-project
Its mirror is [`notes/hackmd/arch2026-term-project.md`](notes/hackmd/arch2026-term-project.md); [`scripts/hackmd-push.py`](scripts/hackmd-push.py) pushes it.

- **The mirror is one file but there are several branches.** On a side branch (for example `ftq`) take the newest copy from `ooo` first: `git checkout ooo -- 6-ooo/notes/hackmd/arch2026-term-project.md`. The script stops if a push would drop an entry that is on HackMD.
- **Every day that work happens, append one dated entry** to the end of the *Development log* section of the mirror and push it, before the session ends. Do not wait to be asked.
  At the start of a session run `scripts/hackmd-push.py --check` and look at the last entry's date; if a day is missing, add it first.
- The updates must be meaningful and incremental: what was done, what was measured, what went wrong, what comes next. Do not pad a day with nothing; if nothing was done, say so to the student instead of inventing an entry.
- **Never delete or replace the document.** Append entries; correct earlier text only for errors, and say so in the entry. When a result changes, update the tables in sections 2 to 6 too, and add the date.
- Every number in an entry comes from a file in the repo (`comparison/results/`, `decision.md`, a log) or a run; do not write a number from memory. State negative results as plainly as positive ones.
- Student decisions of the day go into the entry with their D-number; mention a decision only after it is in `decision.md`.
- If the student edited the note on HackMD, the script stops: run `scripts/hackmd-push.py --pull`, merge, and push again. Use `--force` only when the student says so.
- Images must be publicly viewable. Check the page without a login (fetch the public URL) after pushing.
- The API token lives in `~/.config/hackmd.token` (or `$HACKMD_TOKEN`). **Never write it into the repo**, a log, a commit message or the HackMD note.
- Keep the source-code line of the note true (the repository is not public yet; the location is the student's decision).

## Results summary (required after every measurement)

[`comparison/results/summary.md`](comparison/results/summary.md) holds the current numbers of the project in one place: the latest spec-flow row of each configuration, the history of throughput against RSD, the IPC of every program, the area by module, the branch prediction rates, the slowest paths, and the data still missing. The student reads it, and it is the source of the shared Claude Doc "OoO MyCPU 期末專案：數據與表格整理" (https://claude.ai/artifact/S4YA4NgAfPzNWroVeFPFSu). Both tools (Cursor and Claude) keep it current (D-152).

- **Whenever a run gives a number that one of its tables holds** (spec flow, IPC, area, branch counters, a new configuration), update `summary.md` in the same commit as the result: replace that configuration's row in the current tables, write the commit and the date it was measured on, and add a row to the history table. Never delete history rows; correct a wrong number and say so in the commit.
- When a table cannot be brought up to date in that commit (for example the RTL changed but the area was not measured again), add the item to its "Missing data" list instead of leaving an old number unmarked.
- Every number comes from a file or a run named in its table's source column, as for the HackMD log.
- Claude also copies the changed tables into the Claude Doc; Cursor cannot reach it, so it updates `summary.md` only and Claude syncs the doc from it.

## Please do

- Read `PROGRESS.md`, [`MILESTONES.md`](MILESTONES.md) and [`decision.md`](decision.md) before large changes.
- **Commit whenever there is implementation** (RTL, tests, harness, scripts that land in-tree): do not leave working-tree-only code waiting for the student to ask. Prefer **incremental, reviewable commits** — one subsystem or one green test slice at a time. Docs-only / decision-log updates may ride with the related code commit.
- After each such commit: update `PROGRESS.md` (and `decision.md` / ADR when required).
- Whenever adding or modifying an RTL module under `src/main/scala/ooo/`, update [`docs/09-module-spec.md`](docs/09-module-spec.md) (architecture, I/O, cycle/latency) in the same commit (D-057).
- Keep every structure size a **Scala parameter**; name the **RSD-matched** config explicitly.
- Preserve fair comparison rules: same ISA flags, same cache/memory timing story, same workloads.
- When changing microarchitecture, add or update an ADR under [`docs/decisions/`](docs/decisions/).
- Help with debugging: co-sim mismatches, Kanata/Konata traces, partition/event counters, Verilator lint.
- Propose verification before claiming a milestone done (exit criteria in `MILESTONES.md`).
- Prefer extending MyCPU ideas (precise traps, HPM partition, devices) over inventing incompatible SoC semantics.
- When using AI-generated code, leave a short note in the weekly log: tool + what it was used for.

## Please do not

- Do **not** edit Lab 3 graded blanks in `../1-*` … `../5-*` to “finish” this project. Copy what you need into **this** tree.
- Do **not** change the HackMD **requirements** text; only append the development log (instructor approval required for requirement changes).
- Do **not** weaken checks to make green: no skipped tests, no silent lint waivers beyond an agreed `lint.vlt`, no cooked IPC.
- Do **not** claim “beats RSD” without the method in the spec (same sources/flags/timing, `mcycle`/`minstret` protocol, geo-mean).
- Do **not** start width/window/TAGE sweeps before **RSD-matched** boots and compares.
- Do **not** dump a full OoO + dual-issue + deep pipe rewrite in one shot; follow milestones.
- Do **not** invent ISA extensions beyond the allowed set for the comparison builds.
- Do **not** commit huge binary traces or Vivado runs into git without `.gitignore` discipline; keep scripts + tables + small samples.

## Suggested agent workflow

1. Confirm current milestone id from `PROGRESS.md`.
2. State the smallest change and the test that will prove it.
3. Implement; run the relevant sim/tests.
4. Update `PROGRESS.md` (done / blocked / next), append any student decision to `decision.md`, and, if needed, an ADR.
5. If the run gave a number that `comparison/results/summary.md` holds, update it (see the section above).
6. Append the day's entry to the HackMD development log and push it (see the section above).

## Hard technical invariants (from spec)

- Chisel 7 line compatible with course MyCPU (pin **7.16.0**, same as `../build.sbt` and the spec, unless instructor agrees otherwise).
- ISA for comparison: RV32IM + Zicsr / Zicntr / Zihpm / Zifencei as in MyCPU T-series; RSD build disables FP and listed extensions.
- Commit in program order; precise exceptions between commit slots; devices **not** speculative; `fence.i` semantics as specified.
- Speculative load wakeup needs a **stated** replay scheme; LSQ forwarding byte-wise including partial overlap.
- Partition events: every non-commit cycle exactly one event; identity with `mcycle` must hold.
- Emit **Kanata** logs viewable in Konata for both cores.

## Where code goes (ADR-0001, ADR-0010)

- RTL: `src/main/scala/ooo/` (sbt project in this directory, `build.sbt`). Unit and system tests: `src/test/scala/ooo/`.
- Test programs, ACT4 setup and probes: `verif/`. Verilator harness: `sim/`. Golden model: `tools/golden/`.
- RSD and the comparison: `comparison/` (tables, patches, Kanata samples) and `third_party/rsd` (clone; do not rewrite RSD history).
- Benchmarks: `bench/`. Vivado scripts and constraints: `synth/`. Automation: `scripts/`.
- Spec-named files at the top of the fork: `../docs/ooo-harness.md`, `../docs/ooo-configs.md`, `../results/`.
