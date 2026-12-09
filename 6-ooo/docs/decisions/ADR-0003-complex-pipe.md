# ADR-0003: Complex (RV32M) pipe: 3-stage multiplier on issue port 0

- Status: Proposed (routing part awaits student confirmation, see [D-058](../../decision.md))
- Date: 2026-12-09
- Milestone: M4

## Context

RV32M needs a multiplier (3 stages, decided in [D-013](../../decision.md)) and a divider
(variable latency, still open in [D-017](../../decision.md)). The RSD-matched config has
`complexIssueWidth = 1`, so only one issue slot may start a complex op per cycle.

## Decision (implemented, provisional)

- `MulUnit` is a fully pipelined 3-stage unit: stage 1 registers operands (sign/zero extended to 33 bits),
  stage 2 registers the 64-bit product, stage 3 registers the selected half (`MUL` → low, `MULH*` → high).
  Result is written to PRF write port 3 and ROB complete slot 3 at the stage-3 output.
- Ops are killed in every stage when younger than `flushTag` (`AgeTag.isOlder`).
- `IssueQueue` routes ops flagged `isComplex` (RV32M, decoded from funct7 = 0000001) to issue port 0 only.
- `isDivOp` ops (funct3[2] = 1) hit a hardware assert: the divider is not built yet.

## Consequences

- PRF gets a 4th write port (ALU0, ALU1, load, mul); ROB complete gets slot 3.
- Port 1 cannot issue RV32M; this costs IPC when mul-heavy code runs. Measure before tuning.
- The divider will need a variable-latency done signal (D-017); scheduler wake-up must not assume fixed latency.

## Alternatives considered

1. Complex ops on any issue port with arbitration (D-058 option b).
2. Separate mul issue queue.
3. 2-stage multiplier (rejected earlier by D-013).
