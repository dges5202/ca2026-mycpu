# CoreMark fair-IPC gap (M6) — MyCPU +12.9% vs RSD

Numbers from [`ipc.csv`](ipc.csv) (2026-12-18):

| Side | Δinstret | Δmcycle | Fair IPC |
|------|---------:|--------:|---------:|
| MyCPU `RsdMatched` | 299893 | 279935 | **1.0713** |
| RSD freeze +0002 | 299879 | 316006 | **0.9490** |
| Δ IPC | | | **+12.89%** |

Same External CoreMark rev `d5fad6bd`, `ITERATIONS=1`, `-O3 -fno-builtin`. Timed-region
**instret matches within 14 instructions** → same work; MyCPU finishes in fewer cycles.

## Why this is outside the 5% bar (D-085)

D-085 allows a larger gap only if explained before M7. Leading causes (not mutually exclusive):

1. **Intentional microarch differs** ([`docs/02`](../../docs/02-rsd-matched-params.md)):
   - **RAS full snapshot** (D-012) vs RSD’s no RAS restore — CoreMark has call/return traffic;
     RSD cycle accounting puts **br_miss ~21 MPKI / ~24% of cycles** on CoreMark×10
     ([`rsd-cycle-accounting.md`](rsd-cycle-accounting.md)). Better RAS recovery on MyCPU
     can cut mispredict waste without changing retired instruction count.
   - **Ordering violation recover-from-load** (D-015) vs RSD store-refetch — fewer wasted
     instructions after a dependence miss (low event rate on CoreMark, secondary).
   - **CAM IQ wakeup** (D-009) vs RSD producer matrix — latency/select differences can
     change issue bubbles without changing the timed instret stream.

2. **Not explained by compiler flags** — rebuilt MyCPU with RSD’s `-O3 -fno-builtin`;
   instret alignment confirms the gap is microarchitectural, not “different binary work.”

3. **Dhrystone contrast** — same-source Dhrystone is only **+2.7%** (inside 5%). That suite
   is less branch-miss heavy (~4 br_miss MPKI on RSD). Supports “frontend/mispredict”
   as the main CoreMark lever rather than ALU throughput alone.

## Measured: branch mispredicts (2026-12-18)

MyCPU: `Core.io.brMissExec` (mispredict found at execute, non-squashed) and `brMissDecode`
(decode-stage redirect), counted whole-sim in `BenchRunSpec` (`BENCH_ONLY=coremark,dhrystone`).
RSD: `Num of branch prediction misses` (= recovery with `REFETCH_TYPE_BRANCH_TARGET`) and
`... detected on decode` from the Verilator log — the two definitions match.
MPKI = 1000 × events / committed ops, whole simulation including boot.

| Workload | Side | commits | br_miss | br MPKI | br@decode | dec MPKI |
|----------|------|--------:|--------:|--------:|----------:|---------:|
| CoreMark ×1 | MyCPU | 324785 | 4629 | **14.25** | 500 | **1.54** |
| CoreMark ×1 | RSD (own build, `rsd-default-fixedlat`) | 323882 | 7006 | **21.63** | 4350 | **13.43** |
| Dhrystone (same source) | MyCPU | 1100971 | 4361 | **3.96** | 11278 | **10.24** |
| Dhrystone (same source) | RSD (`rsd-mycpu-dhrystone`) | 1181061 | 7291 | **6.17** | 18023 | **15.26** |

Findings:

- On CoreMark MyCPU has **34 % fewer exec mispredicts** and **~9× fewer decode redirects**;
  total frontend redirects 5129 vs 11356. At ~10–13 cycles per exec miss and ~4–5 per decode
  redirect that is roughly 45–50 k cycles, vs a whole-sim gap of ~53 k (314 k vs 368 k).
  So the CoreMark gap is almost entirely **fewer mispredicts**, not issue/select throughput.
- Dhrystone also shows fewer redirects on MyCPU (−36 % exec, −33 % decode), but there the
  IPC delta is only +2.7 %, so the effect there is smaller / partly offset.
- Because RSD’s predictor is the thing being matched, this is a **predictor-behaviour
  difference, not just RAS snapshot restore**: the decode-redirect count (500 vs 4350) is the
  biggest outlier and points at BTB/target handling (e.g. direct jal/branch targets known
  at fetch on MyCPU, BTB alloc/tag/update policy) rather than only returns.
  Not yet root-caused; cause candidates still to be tested (D-012 RAS restore, D-073/D-075
  deferred training, BTB alloc/aliasing, wrong-path update).

## Next steps (not done)

- Root-cause the decode-redirect gap (e.g. dump BTB hit/miss per branch class on MyCPU vs the
  RSD `rsd-brtrace` run in `comparison/raw/rsd-brtrace`).
- Kanata / commit-PC match on CoreMark timed region (M6 exit).
- Ablation: turn off RAS restore / match RSD BTB policy on MyCPU and re-measure.

## Status

**Do not claim “within 5% on CoreMark” yet.** The gap is explained to the mispredict level
(MyCPU predicts better than the RSD it should match); fixing it means either aligning the
predictor to RSD (Phase 1 intent) or recording it as an intentional difference (decision needed).


## Update 2026-12-18 (D-096 divider, D-097 same binary)

Same source, flags and link order on both cores; `PAD` bytes inserted between `core_matrix.o` and `core_state.o`:

| pad | 0 | 128 | 256 | 384 | 512 | 640 | 768 | 1024 | 1280 | 1536 | mean |
|---|---|---|---|---|---|---|---|---|---|---|---|
| MyCPU IPC | 1.0854 | 1.0837 | 1.0773 | 1.0892 | 1.0778 | 1.0817 | 1.0844 | 1.0849 | 1.0730 | 1.0882 | **1.0826** |
| RSD IPC | 0.9217 | 0.9360 | 0.9311 | 0.9421 | 0.9305 | 0.9314 | 0.9303 | 0.9255 | 0.9153 | 0.9200 | **0.9284** |

- Gap **+16.6 %** on the means; layout moves each core by about ±1.5 %. "RSD had bad layout luck" is refuted.
- RSD decode redirects are 4636 to 5002 in every layout; MyCPU's are 464 to 547.
- RSD BTB lookups of the hot `ret` in `core_state_transition` hit almost always; the decode flush comes from the BTB target (last return address) disagreeing with the RAS. MyCPU has the same structure on paper, so the difference is still not root-caused.
- Other benches show the same pattern (see `ipc.csv`): `qrduino` +29 %, `sglib-combined` +34 %, `slre` +30 %, `huffbench` +15 %, `nsichneu` +16 %, `ud` +12.5 %, all with equal instruction counts. They are call / return / branch heavy.


## Predictor trace, same-source CoreMark pad0 (2026-12-19)

Both cores run the same binary (`coremark-pad0`); RSD with `DECFLUSH-dump.patch` (decode flushes, with time) and `BTBTRACE-dump.patch`
(BTB lookups and writes); MyCPU with `BENCH_DECLOG`. Raw: `comparison/raw/cm-trace-pad0/`.

- Decode flushes (whole run, incl. UART printing): RSD 4311, MyCPU 496. Without the UART polling and printf (`serial_out_char`,
  `platform_putchar`, `ee_printf`, `number`, about 1355 in RSD) the gap stays: `core_state_transition` 1396 vs 62,
  `core_bench_state` 531 vs 33, `core_bench_list` 460 vs 21.
- Most RSD flushes are `jal` (ttype 1) at sites that flush hundreds of times: `core_state_transition+628` (`j 307c`) 204 times, MyCPU once.
- At that site the BTB has the entry (BTB write 322 times, lookup `hit=1` 1076 of 1086) and 193 of 204 flushes come 2 cycles after a
  `hit=1` lookup, with `pred = pc+4`: the jal is predicted **not taken despite the BTB hit**.
- Cause in RSD: `brPredTaken = PHT[MSB] && btbHit` (`Gshare.sv`), for every BTB hit, jal / jalr / ret included. A jal needs a taken PHT
  counter at (pc ^ history). The RSD trace shows PHT counter < 2 on 8744 of 28671 BTB-hit unconditional lookups (30 %); the same
  count in MyCPU is 8 % (476 + 487 of 12762 lookups).
- MyCPU predicted every BTB-hit jal / jalr / ret as taken regardless of the PHT. Not a recorded decision. `gateUncondByPht = true`
  (on by default since D-098; `BP_NOGATE=1` in the bench specs gives the old behaviour) makes MyCPU RSD-like. Measured with it on: Dhrystone 770448 cycles (was 770445), CoreMark 277567 (was
  276290, -0.5 %), slre IPC 1.1833 (was 1.2081, RSD 0.9288), ud unchanged. So the missing gate is real but explains only a
  fraction; the larger part is that RSD's PHT counters at these entries are much lower than MyCPU's for the same program
  (open: wrong-path training, history pollution, PHT write path).


## Root cause: RSD's global history (2026-12-19, D-098 follow-up)

PHT traces on both cores (RSD `PHTTRACE-dump.patch`, MyCPU `comparison/mycpu-patches/PHTTRACE-printf.patch`; raw in
`comparison/raw/pht-trace/`; per-branch table `scripts/pht-trace-mispredicts.py`):

- The gap is EX mispredicts, not decode redirects: RSD 7394, MyCPU 4511 on the same 299894 instructions. Turning
  RSD's PHT gate off (RSD experiment) cut its decode flushes 4743 -> 1763 but cost 2300 cycles, so decode flushes are cheap.
- The extra mispredicts are on the same conditional branches, executed the same number of times on both cores (for
  example `core_state_transition+24`: 1024 executions, RSD 274 mispredicts, MyCPU 56); wrong-path PHT updates are few.
- Layout: the two linker scripts order the functions differently (RSD's `*(.text)` puts `main` last). A MyCPU build
  with RSD's addresses modulo 64 KiB (`bench/coremark-mycpu/link-rsdlayout.ld`, `NAME=coremark-rsdlayout
  LDSCRIPT=... scripts/build-coremark-mycpu.sh`) gives IPC 1.0402 instead of 1.0804 and 4978 mispredicts: about a
  quarter of the gap.
- With the same addresses, the history seen at a branch still differs: at `core_state_transition+24` RSD has 187
  distinct histories over the 1024 executions, MyCPU 47. RSD restores the history at the branch's WB, but fetch is
  redirected one cycle later (`RecoveryManager`: `toRecoveryPhase` in `PHASE_RECOVER_0`), and the wrong-path IF group of
  that cycle shifts the restored history (`Gshare.sv` takes `updateBrHistory = !regStall && valid`). In the trace, the
  first lookup at the new path had the restored history shifted by one more bit after 1581 of the 7100 mispredicts.
  RSD also shifts for a BTB-hit conditional branch in the slot after a predicted-taken jump.
- MyCPU with both (`ghShiftOnRestore`, `ghShiftAfterJump`, D-098): CoreMark 312789 cycles, IPC 0.9588 vs RSD 0.9217
  (**+4.0 %**), mispredicts 6672; with RSD's layout 0.9531 (+3.4 %), 6748.
