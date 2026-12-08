# BPW-6+7 @ CoreMark ×10 (under freeze+0002)

| Config | CoreMark/MHz | Fair IPC | br@decode MPKI |
|--------|-------------:|---------:|---------------:|
| freeze+0002 | 3.199909 | 0.959545 | 9.623 |
| BPW-6+7+0002 | 3.199909 | 0.959545 | 9.623 |
| Δ | **+0.000%** | **+0.000%** | 0 |

1-iter under same 0002 tree also matched freeze pad0 (CM 3.167253).

## vs earlier fixed-lat CM×10 (pre-0002 / older hex)

| Config | CoreMark/MHz | br@decode MPKI |
|--------|-------------:|---------------:|
| freeze | 3.190981 | 11.088 |
| BPW-6+7 | 3.214305 | 9.290 |
| Δ | +0.73% | −1.8 |

## Interpretation

- Under **current** freeze+`0002` (minstret ports change `core_portme.c` → different code layout), BPW-6+7 shows **no CM×10 gain** — inside D-044 ~2% floor and currently a flat zero.
- Earlier +0.73% was real on that hex/layout; **layout-sensitive** (D-044). Do not treat fetch-RAS as a proven IPC win until Embench / pad-stable A/B.
- Direction still plausible for MyCPU (RAS restore remains spec-required); claim bar raised.
