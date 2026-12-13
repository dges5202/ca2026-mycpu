# Architecture Decision Records

Name files `ADR-NNNN-short-title.md`.

## Template

```markdown
# ADR-NNNN: Title

- Status: Proposed | Accepted | Superseded
- Date: YYYY-MM-DD
- Milestone: M?

## Context

## Decision

## Consequences

## Alternatives considered
```

## Index

| ID | Title | Status |
|----|-------|--------|
| [ADR-0001](ADR-0001-rtl-layout.md) | RTL / sbt layout: root sbt project | Accepted (D-025) |
| [ADR-0002](ADR-0002-rename-recovery.md) | Mispredict rename recovery: ROB walk | Accepted (D-008) |
| [ADR-0003](ADR-0003-complex-pipe.md) | Complex (RV32M) pipe: 3-stage mul + early-termination div on issue port 0 | Accepted (D-059, D-060, D-062) |
| [ADR-0004](ADR-0004-load-wakeup-replay.md) | Speculative load wakeup + squash-all-issued-after replay | Timing/replay superseded by ADR-0005 |
| [ADR-0005](ADR-0005-true-spec-wakeup-and-ordering.md) | True speculative wakeup, 1-cycle squash window, ordering-violation recovery + RSD dependence predictor | Accepted (D-078, D-015, D-077) |
