# Embench-IoT harness notes (pre-M6)

## Pin

| Item | Value |
|------|--------|
| Repo | https://github.com/embench/embench-iot |
| Tag / rev | `embench-1.0` @ `0466a18e4f6b47e19598d7c6ba72916d54b68f65` |
| Local clone | `third_party/embench-iot/` (gitignored; fetch via script) |
| Spec | `CPU_MHZ=1`; report geo-mean; soft-float benches separate |

Fetch:

```bash
scripts/fetch-embench.sh
```

## RSD memory budget

RSD test ROM is **64 KiB** (`RSD_ROM_PHYSICAL_END = 0xffff`, code after 4 KiB pad).  
Embench 1.0 targets ≤64 KiB text and ≤64 KiB RAM — **borderline** for RSD’s single ROM image; expect some boards to need a larger map or per-bench stripping before they link. Do not assume every bench fits until a size table is filled (M6).

## Bench inventory (19)

| Bench | Soft-float / libm? | Planned status |
|-------|--------------------|----------------|
| aha-mont64 | no | try first |
| crc32 | no | try first |
| cubic | **yes** (math.h / double) | soft-float group / exclude from integer geo-mean |
| edn | no | try first |
| huffbench | maybe (check) | try; reclassify if libm |
| matmult-int | no | try first |
| minver | **yes** | soft-float group |
| nbody | **yes** | soft-float group |
| nettle-aes | no | try first |
| nettle-sha256 | no | try first |
| nsichneu | no | try first (often large) |
| picojpeg | no | try first (often large) |
| qrduino | no | try first |
| sglib-combined | no | try first |
| slre | no | try first |
| st | **yes** | soft-float group |
| statemate | no\* (`float`→`int` trick) | try as integer |
| ud | no\* (ints) | try first |
| wikisort | maybe | try; reclassify if libm |

\*Verify when porting; source comments claim no real FP.

## Port plan (not started)

1. Shared `support/` : `start_trigger` / `stop_trigger` → `csrr mcycle` + `csrr minstret` (same as D-043).  
2. RSD: one Makefile variant under `third_party/rsd/.../Embench/` **or** build hex outside and load like CoreMark.  
3. MyCPU: same C flags as freeze (`-march=rv32im_zicsr_zifencei -mabi=ilp32`, picolibc).  
4. Fill a size table (text/data) before claiming “all that fit”; list exclusions in `comparison/results/`.

## Status

- [x] Clone + pin documented  
- [ ] Link / size probe on RSD  
- [ ] Timed IPC geo-mean on RSD freeze  
- [ ] Same on MyCPU after M6  
