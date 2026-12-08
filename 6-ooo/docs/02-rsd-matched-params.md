# RSD-matched parameter table

Source: RSD v1.2.0 `Processor/Config/MicroArch.toml` (+ cited SV).  
MyCPU column: fill when `CoreConfig` exists.

| Parameter | RSD v1.2.0 (FP pipe off) | MyCPU `RsdMatched` | Match? | Notes |
|-----------|--------------------------|--------------------|--------|-------|
| Fetch / decode / rename / dispatch width | 2 | | | |
| Commit width | 2 | | | |
| Fetch crosses I$ line? | No (`ICacheHitLogic`) | | | Line 8 B |
| I$ line size | 8 B | | | |
| I$ size / assoc | 4 KiB / 2-way | | | NRU |
| D$ size / assoc | 4 KiB / 2-way | | | WB, tree-LRU |
| D$ MSHRs | 2 | | | |
| Memory entry width | 64 bit | | | |
| Mem extra delay | 0–9 rand → **fixed** for fair run | | | Spec: fluctuation range 1 |
| Active list (ROB) | 64 | | | |
| Issue queue | 16 | | | |
| Load queue | 16 | | | |
| Store queue | 16 | | | |
| Physical regs | 64 | | | |
| Replay queue | 20 | | | |
| IQ select policy | position-based, interleaved between the 2 int pipes (`InterleavedPicker`) | same (D-023) | | oldest-first (age matrix, D-022) is an improvement option |
| Flush range check | head/tail range (`SelectiveFlushDetector`) | wrap-bit age tag (D-021) | equivalent | same result, different encoding |
| Int issue pipes | 2 | | | |
| Complex (mul/div) | 1 | | | |
| Load / store pipes | 1 / 1 | | | |
| FP pipe | disabled | disabled | | |
| gshare table | 2048 × 2-bit | | | 10-bit global hist |
| BTB | 1024, partial tags | | | |
| RAS | 4 | | | |
| Mem dep table | 1024 by load PC | | | |

## Cannot match / intentional differs (list explicitly)

| Item | Why |
|------|-----|
| IQ wakeup | RSD uses dependency matrix (`ProducerMatrix`); we use **CAM tag** ([D-009](../decision.md)) |
| RAS recovery | Whole-RAS snapshot ([D-012](../decision.md)) may differ from RSD’s lighter restore — confirm when reading RSD RAS |
| FP / Zba / Zicond / Zicfilp | Disabled for comparison freeze (both cores) |
| (more) | Fill as implementation proceeds |

## Measurement alignment checklist

- [ ] Same GCC + flags + opt level  
- [ ] Timed code address ≡ way size (2 KiB) modulo  
- [ ] Kanata commit PC regions match  
- [ ] `mcycle`/`minstret` read protocol  
- [ ] Fixed memory delay both sides; miss latency written here: _____ cycles  
