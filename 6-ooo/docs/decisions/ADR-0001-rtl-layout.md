# ADR-0001: RTL / sbt layout

- Status: Accepted (2026-12-08, [D-025](../../decision.md))
- Date: 2026-12-08
- Milestone: M0

## Context

Need a Chisel 7.16.0 project for the OoO core without corrupting Lab 3 graded trees.

Options:

1. **Standalone sbt** under `rtl/` (or repo root) in this term-project directory  
2. **Copy/adapt** selected MyCPU `common/` / peripheral sources into this tree  
3. **sbt depends on** a published/local MyCPU subproject (fragile for course pins)

## Decision

**Standalone sbt project at the term-project repository root** (student's choice, D-025). Sources go
under `src/main/scala/ooo/...`; Lab 3 code is copied (vendored) with provenance, under
`vendor/mycpu-lab3` first; T4 is copied in after the student finishes it. Pins match Lab 3:
sbt 1.13.1, Scala 2.13.18, Chisel 7.16.0. Building M1 waits for T4 (D-018).

## Consequences

- Clean separation from Lab blanks  
- Some duplication of UART/CLINT/testbench code until abstracted  
- Version pins (Chisel/Scala) should match course MyCPU for sanity  

## Alternatives considered

- Developing only inside `ca2026-mycpu/6-ooo/` — rejects: mixes graded lab gates with term scope; harder AI/`AGENTS` policy split  
