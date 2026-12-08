# Embench Verilator timed run (freeze, D-046)

Board: `bench/embench-rsd/` (mcycle/minstret triggers). MAX_INSN=80000000.
Benches: qrduino

| Bench | Cycles | Instret | Fair IPC | Verify | RunTest |
|-------|-------:|--------:|---------:|--------|---------|
| qrduino | 4780675 | 2830087 | 0.591985 | OK | rc=0 |

## Notes

- Raw: `comparison/raw/rsd-embench-run/<bench>/`
- Test dirs (gitignored via third_party/rsd): `Verification/TestCode/Embench/`
- Soft-float benches still excluded.
