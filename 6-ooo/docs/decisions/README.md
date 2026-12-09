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
| [ADR-0003](ADR-0003-complex-pipe.md) | Complex (RV32M) pipe: 3-stage mul + early-termination div on issue port 0 | Accepted (D-059, D-060); writeback port 4 Proposed (D-061) |
