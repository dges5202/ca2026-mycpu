# Embench Verilator timed run (freeze, D-046)

Board: `bench/embench-rsd/` (mcycle/minstret triggers). MAX_INSN=80000000.
Benches: picojpeg

| Bench | Cycles | Instret | Fair IPC | Verify | RunTest |
|-------|-------:|--------:|---------:|--------|---------|
| picojpeg | 3118452 | 3593244 | 1.152252 | OK | rc=0 |

## Notes

- Raw: `comparison/raw/rsd-embench-run/<bench>/`
- Test dirs (gitignored via third_party/rsd): `Verification/TestCode/Embench/`
- Soft-float benches still excluded.
