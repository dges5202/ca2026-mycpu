# Branch Prediction (for discussion)

> Status: **discussion draft**, compiled by Claude Code on 2026-12-08. RSD's behavior was confirmed by reading the `third_party/rsd` v1.2.0 source code;
> items marked "to be confirmed" are details not yet read. The "recommendations" in this document are Claude's proposals; once the student decides, they are written up as D-NNN in `decision.md`.
> Goal (student, 2026-12-08): 分支預測**最低限度要和 RSD 打平，最好能贏**。 (student: "Branch prediction should **at minimum tie RSD, and ideally beat it**.")

## 1. Why it is central

- The pipeline is split the same way as RSD (D-016), so a branch only learns it was mispredicted in Writeback, and the front end has to refetch everything. Each misprediction costs roughly "front-end depth + recovery time" cycles; multiplied by the width of 2, that is the number of wasted instruction slots.
- RSD-matched's commit limit is 2 instructions per cycle, so to win at the same width we must reduce the number of "cycles with no commit," and mispredictions are usually among the top causes (the actual share must be measured with RSD's counters in M6).
- Counters required by the spec: the MPKI (mispredictions per thousand retired instructions) for each of the three kinds of misprediction (conditional branch, BTB, RAS), plus the misprediction penalty in cycles.

## 2. What RSD v1.2.0 actually does (confirmed by reading the source)

### 2.1 Fetch stage: BTB + gshare (`FetchUnit/`)

| Item | RSD's approach | Source |
|------|-----------|------|
| BTB size | 1024 entries, index = `PC[11:2]` | `FetchUnitTypes.sv` `ToBTB_Index` |
| BTB tag | **Only 4 bits** (partial tag), so false hits occur | `BTB_TAG_WIDTH = 4` |
| BTB stored target | Only the low 13 bits of the target address are stored; the upper bits are borrowed from the current PC | `BTB_CONTENTS_ADDR_WIDTH = 13`, `ToRawAddrFromBTB_Addr` |
| When the BTB is written | An entry is created only when the branch is **actually taken** | `BTB.sv` "Make BTB entry when branch is Taken" |
| Entry size | 1 + 4 + 13 = 18 bits, which fits exactly into one 18-bit-wide BRAM | Comment |
| PHT | 2048 2-bit saturating counters, reset to "weakly taken" (2) | `Gshare.sv` |
| Index | 11 bits taken from `PC`, with the **global history (10 bits) XORed into the upper 10 bits of the index** | `ToPHT_Index_Global` |
| When the history advances | Only on a **BTB hit that is a conditional branch** is it speculatively shifted left and filled with the predicted direction | `Gshare.sv` lines 151–158 |
| History on a misprediction | Restored from the history snapshot carried by the branch, then the actual direction is appended | Lines 208–215 |
| When the PHT is updated | Updated by the results of executed branches (through a 32-entry queue), not at commit; **wrong-path branches also update it** (see 8.1) | `brResult`, `phtQueue` |
| Direction prediction requires a BTB hit | Yes: a conditional branch not in the BTB is treated as not taken | `updateHistory = btbHit && isCondBr` |

### 2.2 Decode stage: correction and RAS (`Decoder/DecodedBranchResolver.sv`)

- **A non-branch predicted as taken** (caused by a 4-bit tag false hit): detected in decode, which flushes the following instructions and restores the correct PC.
- **`jal`**: decode computes the target; if the fetch stage did not predict it correctly, it redirects in decode.
- **The RAS is in decode, not fetch**: 4 entries; a `jal`/`jalr` call pushes the next PC, and a `jalr` return pops it and redirects to that address in decode. So if the fetch stage did not predict the return target from the BTB, every return costs a few extra bubble cycles in decode.
- **The RAS is never restored at all** (confirmed, see 8.2): calls/returns on the wrong path corrupt the RAS.
- Serializing instructions also trigger a flush of the following instructions in decode.

## 3. What the spec requires of us

- gshare: **use RSD's indexing scheme** and table size (for RSD-matched).
- TAGE: a bimodal base table + several tagged tables, with history lengths in a geometric series; switchable with gshare via a parameter.
- BTB (1024, partial tag) and RAS (4 entries).
- On a misprediction, restore the rename map, free list, **global history, and RAS** (our RAS uses a full snapshot, D-012).
- Definition of storage: the bit count of each table in the direction predictor (counters, tags, useful bits), **reported per table**.
- Attribution experiment: "TAGE replacing gshare, same storage." Optional: compare TAGE and gshare at 4 / 16 / 64 Kbit.
- Storage of RSD's gshare: 2048 × 2 bits = **4 Kbit**. So "TAGE with the same storage" is only 4 Kbit, which is very small.

## 4. Where we can beat RSD (same 2-wide)

Ranked by "my estimated impact / cost"; the actual ranking will be set after M6 measures the causes of RSD's mispredictions.

| # | RSD's weakness | Our fix | Estimated benefit | Cost | Category |
|---|-----------|-----------|---------|------|------|
| 1 | RAS not restored; the wrong path corrupts it | Full snapshot restore (D-012, already required by the spec) | Medium: more accurate returns for recursion and deep call chains | Low | Required by spec; RSD-matched has it too |
| 2 | Returns only get their target from the RAS in decode | BTB marks "this is a return," and the RAS is used for prediction already in **fetch** | Medium: saves a few cycles per return | Low–medium | Improvement item |
| 3 | Direction prediction uses only 10 bits of history | TAGE (same 4 Kbit, then try larger) | Program-dependent; usually noticeable for CoreMark-type workloads | High | Spec attribution item |
| 4 | Conditional branches not in the BTB are always treated as not taken | In decode, look up the PHT again for conditional branches that missed in the BTB; if predicted taken, redirect in decode | Low–medium | Medium | Improvement item |
| 5 | BTB tag is only 4 bits, causing false hits | Widen the tag (costs BRAM width) | Low: false hits are corrected in decode, so the penalty is small | Low | Improvement item |
| 6 | Misprediction recovery has to wait for a walk | Single-cycle checkpoint restore (an improvement after D-008) | Medium: saves a few cycles per misprediction | Medium–high | Improvement item |
| 7 | The PHT is updated at execute and may be polluted by the wrong path (to be confirmed) | Update at commit instead, or use only correct-path results | Low | Low | Improvement item |
| 8 | Indirect jumps (non-return `jalr`, e.g. switch tables, function pointers) rely only on the BTB's last target | ITTAGE or a history-indexed indirect predictor | Program-dependent; may be noticeable for some of Embench | High | Not required by spec; optional |
| 9 | Cross-line fetch is limited; when a taken branch is in the first slot, the second slot is wasted | Cross-line fetch | Interacts with prediction | Medium | Spec attribution item (fetch) |

## 5. Strategy recommendation: tie first, then win

1. **First make RSD-matched achieve the same prediction behavior as RSD**: the same BTB (4-bit tag, written only when taken), the same gshare indexing and history rules, and the same PHT initial values. The only deliberate difference is that the RAS is restored (required by the spec). That way the MPKI should be close to RSD's, serving as the "tie" baseline.
2. Use the counters to measure both sides' conditional-branch, BTB, and RAS MPKI and confirm they really tie; if they do not, we did something wrong and must fix that first.
3. Then enable one improvement item at a time (items 2, 3, 4, 6, … in the table above), and report the IPC change of each relative to RSD-matched (attribution).
4. Per the spec, first compare TAGE at the same 4 Kbit; if there is time, also compare at 16 / 64 Kbit.

## 6. Key TAGE design points (to be decided later)

- Structure: one bimodal base table (no history) + N tagged tables, with history lengths in a geometric series (e.g. 5, 15, 44, 130). Each entry has: a prediction counter (3 bits), a partial tag, and a useful bit.
- Prediction: use the table with "the longest history and a tag hit"; if none hit, use the base table.
- Update: on a misprediction, allocate a new entry in a table with longer history (looking for one with useful = 0); useful bits are cleared periodically.
- Speculative update and restore of long histories: use a circular history buffer + "folded history" (compressing the long history to the index width), so that on a misprediction only the buffer pointer needs to be restored.
- 4 Kbit is very small: we need to decide the number of tables, the size of each, and the tag width so that the total bit count is ≤ 4096, and list them per table.

**2026-12-19: Already built into the core (`CoreConfig.Tage`, exactly 4096 bits).** The configuration, per-table bit counts, and CoreMark results are in [`m7-attribution.md`](../comparison/results/m7-attribution.md). The history is carried directly as 44 bits and fully restored on a misprediction, without a circular buffer; a single-cycle lookup is assumed, and timing has not been verified yet.

## 7. For the student to decide (recommended order)

| # | Topic | Options | Claude's recommendation | **Student's decision** |
|---|------|------|-------------|--------------|
| BP-1 | Whether RSD-matched's prediction behavior follows RSD exactly (including the 4-bit tag, writing the BTB only when taken, and the decode-stage RAS) | Copy exactly / partially improve | Copy exactly, with RAS restore as the only exception (required by spec) | Copy (D-027) |
| BP-2 | Priority order of improvement items | Per the table above | First measure RSD's MPKI (M6), then rank | Measure first, then rank (D-028) |
| BP-3 | PHT update timing | At execute / at commit | RSD-matched follows RSD; improved configurations try commit first | Same as RSD for now, revisit later (D-029) |
| BP-4 | Number of TAGE tables and history lengths | Configure within the 4 Kbit budget | Discuss in detail once BP-1 and BP-2 are settled | **4 Kbit configuration decided and tried on RSD (D-041)**: CM −14% / Dhry +2%; see leaderboard |
| BP-5 | Indirect jump prediction | Don't do / do | Don't do for now; optional | Listed as an intended goal, but expected not to get done (D-031) |

## 8. Confirmed RSD details (source read on 2026-12-08)

### 8.1 The PHT / BTB are updated as soon as a branch "finishes executing," and wrong-path branches also update them

- The update source is `brResult`, sent from the Writeback stage of the integer pipeline (`IntegerRegisterWriteStage.sv` lines 109–110): as long as a branch has **finished executing and has not been flushed**, it counts as valid. It does not wait for commit.
- Therefore: before an older branch has computed "I was mispredicted," younger branches on the wrong path that have already finished executing also update the PHT and BTB (pollution).
- Another detail: the new value written back to the PHT is "the old counter value read at fetch time ± 1" (`phtPrevValue` travels with the instruction), not a fresh read at update time. When the same counter is updated by two branches in quick succession, the later write overwrites the earlier one.
- When more than one update happens at the same time, the extras are queued in a 32-entry queue and written later when idle.
- History restore on a misprediction: conditional branch → "that branch's history snapshot shifted left by one, with the actual direction appended"; jump instruction → the snapshot is used directly.

### 8.2 The RAS is never restored at all

- The RAS (`Decoder/DecodedBranchResolver.sv` lines 35–60) is cleared only on reset, and otherwise only pushes/pops when decode completes. The module is not connected to any recovery signal.
- So calls / returns decoded on the wrong path permanently modify the RAS, and it is not recovered after a misprediction.
- Per the spec we must restore it (D-012 full snapshot); this is the only deliberate difference between RSD-matched and RSD (D-027).

### 8.3 `jal` / `jalr` also go into the BTB

- The BTB is written whenever any branch is **taken**; `jal` and `jalr` are always taken, so they all go into the BTB, which stores "where it jumped last time" (the low 13 bits of the target).
- So the fetch stage's prediction for a return is really the BTB's memory of "the address the return went back to last time." When the same function is called from different places, this guess is often wrong and has to wait for decode to correct it using the RAS (a few extra bubble cycles), and the RAS itself may have been corrupted by the wrong path.
- Non-return `jalr` (function pointers, switch tables) likewise relies only on the BTB's last target; decode does not correct it, and whether it was right is only known after execution.

### 8.4 Other

- `Bimodal.sv` is used only when `USE_GSHARE` is not defined; the default is gshare (`BranchPredictor.sv`).

### 8.5 What "copy" means for D-027

Copying means RSD-matched must also (each item maps to a weakness number in Section 9): update the PHT/BTB as soon as a branch finishes executing (including wrong-path pollution), use the old counter value from fetch time ± 1, put `jal`/`jalr` into the BTB, and have returns corrected by the RAS in decode. The only exception is that the RAS is restored on a misprediction.
Each of the weaknesses above can become a later improvement item (Section 4, items 2 and 7), ranked per D-028 after measuring first.

## 9. RSD branch-prediction weakness list (improvement candidates)

> Each item is "RSD's current behavior = the behavior RSD-matched copies (D-027)." Before changing any item later, measure first (D-028), then record it as a new D-NNN,
> and fill in the D number in the "Status" column of the table below. Improvements go only in non-RSD-matched configurations, behind a parameter switch, so that attribution is possible.
> "Measurement" is the counter used to judge whether the item is worth changing (most are already covered by the event counters required by the spec).

| ID | Weakness (RSD's current behavior) | Why it costs performance | Possible fix | Measurement | Status |
|------|-----------------|---------------|-----------|---------|------|
| BPW-1 | The PHT / BTB are updated as soon as a branch **finishes executing**, and wrong-path branches also update them | The prediction tables are mistrained by the wrong path | Update at commit instead, or accept only correct-path results | Conditional-branch MPKI: RSD-matched vs. modified | **Approximation tried (D-037)**: in the misprediction cycle, only the mispredicted branch is allowed to update + the queue is dropped; CM **+1.1%**, Dhry ≈0. **Do not stack it on BPW-6+7 by default (D-038)**: when stacked, CM drops to +0.4%. See `comparison/results/rsd-bpw1-no-wrongpath-update.md`, `rsd-bpw6-7-1-stack.md` |
| BPW-2 | The PHT writes back "the old value from fetch ± 1" without rereading | Consecutive updates to the same entry overwrite each other, so the counter changes incorrectly | Reread the counter at update time (read-modify-write) | Conditional-branch MPKI | **Tried (D-039)**: CM **+0.72%**, Dhry ≈0; behind BPW-6+7 / BPW-1. See `comparison/results/rsd-bpw2-pht-rmw.md` |
| BPW-3 | The BTB tag is only 4 bits | False hits treat non-branches as branches, requiring a flush in decode | Widen the tag | Number of decode-stage flushes (new counter) | **Tag 4→8 tried on RSD (D-033)**: **no gain** on CoreMark/Dhrystone; low priority for MyCPU. See `comparison/results/rsd-bpw3-btb-tag8.md` |
| BPW-4 | The BTB is written only when taken; conditional branches not in the BTB are always predicted not taken | Mispredicted every time before the first taken; must be relearned after being evicted from the BTB | Look up the PHT again in decode / or also allocate BTB entries on not-taken | Count of "BTB miss and actually taken" | **BTB alloc-on-NT tried (D-036)**: **CM −4.7%** (weakly-taken initial value); do not use on its own. See `comparison/results/rsd-bpw4-btb-alloc-nt.md` |
| BPW-5 | The BTB stores only the low 13 bits of the target; the upper bits are borrowed from the current PC | Jumps beyond an 8 KiB range get the wrong target (usually does not happen in small programs) | Store the full target | Number of BTB target errors | To be measured (copied); expected impact is small |
| BPW-6 | In fetch, a return can only use the BTB's "last target"; it is corrected by the RAS only in **decode** | When the same function is called from multiple places, each return costs a few extra bubble cycles | BTB marks "this is a return," and the RAS is used for prediction already in **fetch** | Number of RAS-related decode redirects, return MPKI | **Tested together with BPW-7 (D-035)**: CoreMark +1.2%, Dhrystone +1.9%, Dhry br@decode −38%; high-priority improvement for MyCPU. See `comparison/results/rsd-bpw6-7-fetch-ras.md` |
| BPW-7 | The RAS is **not restored** on a misprediction | Wrong-path calls/returns permanently corrupt the RAS | Snapshot restore | Return MPKI | **RSD-matched must still do it** (spec, D-012, D-027). Experimented on RSD (D-034): CoreMark **+0.8%**, Dhrystone **−4%** — restoring is not free IPC; see `comparison/results/rsd-bpw7-ras-restore.md` |
| BPW-8 | gshare with only 10 bits of global history | Branches with long-distance correlation are predicted poorly | TAGE (same 4 Kbit, then try larger) | Conditional-branch MPKI | **4 Kbit TinyTAGE tried (D-041)**: CM **−14%**, Dhry +2%; cannot beat gshare at the same capacity. See `comparison/results/rsd-bpw8-tage4k.md` |
| BPW-9 | Non-return `jalr` (function pointers, switch) relies only on the BTB's last target | Indirect jumps with multiple targets are often mispredicted, and this is only discovered after execution | Indirect predictor (ITTAGE, etc.) | Indirect-jump MPKI (new counter) | Intended goal, expected not to get done (D-031) |
| BPW-10 | Misprediction recovery requires a ROB walk | Each misprediction waits extra cycles for the walk | Rename map checkpoint | Misprediction penalty cycles (measurement required by spec) | Improvement item (D-008 uses walk first) |

**Process for later changes**: pick a BPW ID → confirm the measurement results → record a D-NNN after the student agrees → implement behind a parameter → report the IPC and MPKI change relative to RSD-matched.

## 10. MyCPU improvement priority (converged, D-042 fixed latency)

> Source: [`comparison/results/rsd-bp-experiments-leaderboard.md`](../comparison/results/rsd-bp-experiments-leaderboard.md).\
> RTL changes on RSD serve as a proxy; when implementing in MyCPU, use parameter switches for attribution, and do not enable everything by default.

| Priority | What to do | Basis |
|------|--------|------|
| **P0 (RSD-matched)** | Copy RSD's gshare/BTB behavior; **restore the RAS on a misprediction** (spec / D-012) | D-027; BPW-7 alone is nearly flat |
| **P1 (first winning item)** | **fetch-time RAS + restore** (BPW-6+7) | fixed-lat #1: CM **+0.74%** / Dhry **+2.10%**; CM×10 **+0.73%** |
| **P2 (optional)** | Update the PHT/BTB only on the correct path (BPW-1) | Slightly positive on its own; **do not** stack it on P1 by default (D-038) |
| **Not pursued as an IPC win** | BPW-2 RMW, BPW-3 tag8, BPW-4 alloc-NT, BPW-8 4 Kbit TAGE | Zero gain or clear regression (D-042) |
| **Spec attribution still required** | TAGE vs. gshare at the same storage (a larger budget can be tried separately) | D-041 already lost at 4 Kbit; for the report, not enabled by default |
| **Low priority / optional** | BPW-5 full target, BPW-9 indirect prediction, BPW-10 checkpoint recovery | Measure MPKI before touching them |

**In one sentence:** tie with matched → enable fetch RAS+restore → optionally solo BPW-1 → TAGE only for attribution / further tuning, not as the default winning path.

> **D-045:** After CM×10, TinyTAGE is still **−15.3%** (worse than 1-iter) → not an IPC win, but **spec attribution is still required** / can be tuned further.\
> **D-044:** Before claiming an IPC win, the difference must exceed the layout pad-noise floor (~±2%).\
> **D-046:** Embench now has a freeze baseline (int geo 0.825 / soft 0.587); BPW-6+7 Embench A/B geo **+1.6%** (below the noise threshold), but **slre +11%** → the direction is still worth pursuing.
