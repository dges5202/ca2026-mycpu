# ADR-0001: RTL / sbt layout

- Status: Proposed
- Date: 2026-12-08
- Milestone: M0

## Context

Need a Chisel 7.16.0 project for the OoO core without corrupting Lab 3 graded trees.

Options:

1. **Standalone sbt** under `rtl/` (or repo root) in this term-project directory  
2. **Copy/adapt** selected MyCPU `common/` / peripheral sources into this tree  
3. **sbt depends on** a published/local MyCPU subproject (fragile for course pins)

## Decision

**Pending student choice.** Recommendation: **(1) standalone sbt at repo root or `rtl/`**, selectively vendor only stable peripheral/test helpers from MyCPU with clear provenance comments — do not submodule the whole Lab repo.

## Consequences

- Clean separation from Lab blanks  
- Some duplication of UART/CLINT/testbench code until abstracted  
- Version pins (Chisel/Scala) should match course MyCPU for sanity  

## Alternatives considered

- Developing only inside `ca2026-mycpu/6-ooo/` — rejects: mixes graded lab gates with term scope; harder AI/`AGENTS` policy split  
