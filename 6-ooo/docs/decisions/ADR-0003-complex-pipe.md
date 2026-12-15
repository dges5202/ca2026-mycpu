# ADR-0003: Complex (RV32M) pipe: 3-stage multiplier + early-termination divider on issue port 0

- Issue routing replaced by the complex lane of [ADR-0007](ADR-0007-issue-lanes.md)
- Status: Accepted (routing [D-060](../../decision.md), divider [D-059](../../decision.md), writeback port 4 [D-062](../../decision.md))
- Date: 2026-12-09
- Milestone: M4

## Context

RV32M needs a multiplier (3 stages, [D-013](../../decision.md)) and a divider with early termination
([D-059](../../decision.md), which resolves [D-017](../../decision.md)). The RSD-matched config has
`complexIssueWidth = 1`, so only one issue slot may start a complex op per cycle.

## Decision

- **Routing (D-060, student confirmed):** ops flagged `isComplex` (RV32M, funct7 = 0000001) issue on
  issue port 0 only.
- **Multiplier:** `MulUnit` is fully pipelined, 3 stages: stage 1 registers operands (sign/zero extended
  to 33 bits), stage 2 registers the 64-bit product, stage 3 registers the selected half. 1 op/cycle.
  Ops younger than `flushTag` are killed in every stage.
- **Divider (D-059, student chose early termination):** `Divider` is a restoring radix-2 divider, one
  quotient bit per cycle. The setup cycle takes the magnitudes and skips leading zeros, so only
  `s + 1` iterations run (`s` = bit-length difference). Latency: 2 cycles for divide-by-zero, signed
  overflow and `|x| < |y|`; otherwise `3 + s` (2..34). `IssueQueue.divReady` keeps a second divide
  from issuing while the unit is busy; a flush that kills the request in progress abandons it.
- **Writeback (D-061, confirmed by D-062):** the divider writes PRF port 4 and ROB complete
  slot 4 (spare slot, `nCmp = 5`), so it never conflicts with the multiplier on port 3.

## Consequences

- PRF has 5 write ports (2 ALU, load, mul, div). ROB complete has 5 slots.
- Port 1 cannot issue RV32M; RV32M-heavy code is limited to one complex op per cycle. Measure before tuning.
- Dependents wake through the PRF write, so the variable divide latency needs no fixed-latency assumption.
- `CoreConfig.divEarlyOut` selects the divider (D-081, item 02, 2026-12-15): `true` (default, `RsdMatched`,
  D-083) is the early-termination `Divider`; `false` is `IterDivider`, T2's fixed divider (response in cycle 34,
  1 for divide by zero and signed overflow) behind the same handshake, for the comparison.

## Alternatives considered

1. Complex ops on any issue port with arbitration (D-058 option b; not chosen).
2. Shared PRF write port 3 for mul and div with arbitration (D-061 option a).
3. Fixed 32-iteration divider as in MyCPU T2 (D-017 option a; not chosen).
4. 2-stage multiplier (rejected earlier by D-013).
