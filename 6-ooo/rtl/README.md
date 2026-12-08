# RTL layout

Per [ADR-0001](../docs/decisions/ADR-0001-rtl-layout.md) / [D-025](../decision.md), the **sbt project is at the repo root**.

Chisel sources live in:

```text
src/main/scala/ooo/   # OoO core (M1+ stubs → real modules)
src/test/scala/ooo/   # Elaborate / unit tests
```

`rtl/` is kept only as a pointer so old links do not break. Do not add new sources here.
