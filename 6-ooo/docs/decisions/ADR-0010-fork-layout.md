# ADR-0010: the project lives in the Lab fork as `6-ooo/`

- Status: Accepted (2026-12-22, [D-126](../../decision.md)); supersedes [ADR-0001](ADR-0001-rtl-layout.md)
- Date: 2026-12-22

## Context

The spec puts the core in a task directory `6-ooo/` of the MyCPU tree, with `docs/ooo-harness.md`, `docs/ooo-configs.md` and
`results/...` beside it. ADR-0001 kept the project in a repository of its own so that Lab 3's graded tree stayed untouched until it was
submitted. Lab 3 was submitted on 2026-12-22; the fork has a branch `ooo` for this work, and its `main` stays as submitted.

## Decision

- Branch `ooo` of the fork `ca2026-mycpu`. The project's own tree goes under `6-ooo/`; the files the spec names go to the fork's root
  `docs/` and `results/`.
- The 190 commits of the standalone repository are replayed in order, each with its original tree under `6-ooo/`, a message rewritten
  to the fork's commit rules, the original author date, and an `Imported-from:` trailer. The standalone repository is frozen as the
  record of the original messages.
- The fork's root `AGENTS.md` (Lab 3) keeps governing `1-` to `5-` and the quizzes; `6-ooo/AGENTS.md` governs this project.

## Consequences

- One repository to build, test and publish; the spec's paths hold.
- The sbt project stays a build of its own inside `6-ooo/` until it is joined to the fork's root build (a later decision).
- Every new commit follows the fork's hooks: hash chain, message rules.

## How the replay was done (2026-12-22)

- [`scripts/replay-standalone.py`](../../scripts/replay-standalone.py) with the subjects in
  [`scripts/replay-subjects.tsv`](../../scripts/replay-subjects.tsv): 191 commits (the 190 above and the commit of D-126 itself) on
  top of the fork's `08e310b`.
- Each body names the original commit and quotes its whole message, indented, instead of an `Imported-from:` trailer. The original
  `Co-authored-by:` trailers are kept unchanged (Claude Opus 5.5: 89, Cursor: 92, Grok Build: 10), so the record of AI use survives
  the move. A first replay that quoted only the subject and dropped these trailers was discarded before anything was pushed.
- Checked: the tree at `6-ooo/` of each replayed commit equals its original's tree, nothing outside `6-ooo/` changes, every message
  passes `scripts/commit-msg.hook --stored`, and `scripts/chain.sh verify` accepts the chain.
- Build outputs and clones that git ignores (`build/`, `comparison/raw/`, `third_party/rsd`, `third_party/riscv-isa-sim`,
  `third_party/embench-iot`, `third_party/konata`) were moved into `6-ooo/`; the old paths are symbolic links to them.
- Working notes that stay local (D-127) were then taken out of every commit after `08e310b` with
  [`scripts/drop-local-files.py`](../../scripts/drop-local-files.py), before anything was pushed: `PROGRESS.md`,
  `docs/00-requirements.md`, `docs/07-implementation-outline.md`, `docs/07-lab3-reuse-by-milestone.md`, `docs/papers.md`,
  `notes/learning/baseline-mycpu.md`, `.cursor/rules/ooo-mycpu.mdc`, `notes/hackmd/state.json`. The 8 replayed commits that had
  changed only `PROGRESS.md` were left out, so 183 of the 191 remain; the standalone repository keeps all of them.
