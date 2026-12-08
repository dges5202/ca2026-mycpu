# Benchmarks

Ports shared by MyCPU OoO and RSD: CoreMark, Dhrystone, Embench-IoT.  
Document flags and linker differences per core here as they appear.

| Suite | Location | Notes |
|-------|----------|--------|
| CoreMark | RSD `Verification/TestCode/C/Coremark` + local pin | fair IPC via `0002-ca2026-bench-minstret.patch` (D-043) |
| Dhrystone | RSD External / Dhrystone ports | same fair IPC patch |
| Embench-IoT | `third_party/embench-iot` (gitignored) | pin + fit: [embench.md](embench.md); RSD harness: [embench-rsd/](embench-rsd/) |

Fetch: `scripts/fetch-embench.sh`. Size: `scripts/rsd-embench-size-probe.sh`. Timed: `scripts/rsd-run-embench.sh`.