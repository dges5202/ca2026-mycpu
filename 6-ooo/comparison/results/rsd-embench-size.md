# Embench size probe on RSD link (D-046)

Linker: `rsd-ld.script` — **ROM MEMORY = min(RSD_ROM_SIZE, 32 KiB)**, RAM 32 KiB.
Flags: rv32im + picolibc specs, RSD crt/loader, `bench/embench-rsd/boardsupport.c`.
Soft-float benches (cubic/minver/nbody/st) excluded from this probe.

| Bench | .text | .rodata | .data | .bss | ROM load | RAM | Fit? |
|-------|------:|--------:|------:|-----:|---------:|----:|------|
| aha-mont64 | 5076 | 16 | 244 | 40 | 5336 | 284 | OK |
| crc32 | 3040 | 1040 | 260 | 16 | 4340 | 276 | OK |
| edn | 5888 | 1616 | 244 | 1628 | 7748 | 1872 | OK |
| matmult-int | 3308 | 1616 | 244 | 8020 | 5168 | 8264 | OK |
| nettle-aes | 9004 | 9756 | 788 | 1016 | 19548 | 1804 | OK |
| nettle-sha256 | 12020 | 332 | 332 | 48 | 12684 | 380 | OK |
| nsichneu | 21644 | 16 | 256 | 72 | 21916 | 328 | OK |
| picojpeg | 25728 | 1092 | 248 | 2428 | 27068 | 2676 | OK |
| qrduino | 23020 | 1508 | 260 | 8248 | 24788 | 8508 | OK |
| sglib-combined | 17272 | 816 | 260 | 8692 | 18348 | 8952 | OK |
| slre | 7156 | 273 | 308 | 16 | 7737 | 324 | OK |
| statemate | 9764 | 16 | 244 | 264 | 10024 | 508 | OK |
| ud | 5596 | 96 | 244 | 1780 | 5936 | 2024 | OK |
| huffbench | 7472 | 516 | 260 | 8708 | 8248 | 8968 | OK |
| wikisort | 25808 | 3568 | 260 | 3216 | 29636 | 3476 | OK |

## Notes

- Raw objects/ELFs: `comparison/raw/rsd-embench-size/<bench>/`.
- Next: Verilator smoke on OK benches; print fair IPC from boardsupport counters.
- If large benches OVER 32 KiB ROM region, either enlarge `rsd-ld.script` MEMORY for
  Embench-only builds or exclude them from geo-mean.
