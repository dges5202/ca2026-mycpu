# RSD freeze baseline — fixed memory latency (D-042)

- Freeze: FP/Zba/Zicond/Zicfilp off + `MEM_LATENCY_SIM_LATENCY_FLUCTUATION_RANGE = 1`
- Raw: `comparison/raw/rsd-default-fixedlat/`
- level-1: **PASS**

## Timed scores

| Suite | Score |
|-------|-------|
| CoreMark (`ITERATIONS=1`) | **3.177175**/MHz (314745 cycles) |
| Dhrystone (2000 iters) | **2.475650** DMIPS/MHz (459800 cycles) |
| CoreMark (`ITERATIONS=10`) | **3.190981**/MHz (`rsd-default-cm10-fixedlat`) |

## Whole-sim counters (1-iter)

| Workload | IPC | br MPKI | br@decode MPKI |
|----------|-----|---------|----------------|
| CoreMark | 0.880164 | 21.631 | 13.431 |
| Dhrystone | 1.387362 | 3.361 | 9.765 |

Note: absolute CoreMark is higher than the old random-latency baseline (3.060) because
extra 0–9 cycle mem delays were removed — compare experiments only against **this** freeze.
