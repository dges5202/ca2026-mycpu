# 分支預測（討論用）

> 狀態：**討論稿**，2026-12-08 由 Claude Code 整理。RSD 的行為是讀 `third_party/rsd` v1.2.0 原始碼確認的，
> 標「待確認」的是還沒讀到的細節。本文的「建議」是 Claude 的提案；學生決定後寫成 `decision.md` 的 D-NNN。
> 目標（學生，2026-12-08）：分支預測**最低限度要和 RSD 打平，最好能贏**。

## 1. 為什麼它是核心

- 管線照 RSD 切（D-016），分支在 Writeback 才知道猜錯，前端要整個重抓。每次猜錯大約損失「前端深度 + 恢復時間」個週期，乘上寬度 2，就是浪費的指令槽。
- RSD-matched 的 commit 上限是每週期 2 條，同寬度下要贏，就得讓「沒 commit 的週期」變少，而猜錯通常是前幾名的原因（實際比例要在 M6 用 RSD 的計數器量）。
- spec 要求的計數器：條件分支、BTB、RAS 三種猜錯各自的 MPKI（每千條退休指令的猜錯次數），以及猜錯懲罰週期數。

## 2. RSD v1.2.0 實際怎麼做（讀原始碼確認）

### 2.1 Fetch 階段：BTB + gshare（`FetchUnit/`）

| 項目 | RSD 的做法 | 出處 |
|------|-----------|------|
| BTB 大小 | 1024 格，index = `PC[11:2]` | `FetchUnitTypes.sv` `ToBTB_Index` |
| BTB tag | **只有 4 bit**（partial tag），會誤判命中 | `BTB_TAG_WIDTH = 4` |
| BTB 存的目標 | 只存目標位址低 13 bit，高位元借用目前 PC | `BTB_CONTENTS_ADDR_WIDTH = 13`、`ToRawAddrFromBTB_Addr` |
| BTB 何時寫入 | 只有分支**實際 taken** 時才建立 | `BTB.sv`「Make BTB entry when branch is Taken」 |
| 一格的大小 | 1 + 4 + 13 = 18 bit，剛好塞進一個 18 bit 寬的 BRAM | 註解 |
| PHT | 2048 個 2 bit 飽和計數器，重置成「弱 taken」（2） | `Gshare.sv` |
| 索引 | `PC` 取 11 bit，**global history（10 bit）XOR 到索引的高 10 bit** | `ToPHT_Index_Global` |
| history 何時推進 | 只有 **BTB 命中且是條件分支** 時才推測地左移並填入預測方向 | `Gshare.sv` 151–158 行 |
| 猜錯時 history | 用分支帶著的 history 快照還原，再補上實際方向 | 208–215 行 |
| PHT 何時更新 | 由執行完的分支結果更新（經一個 32 格佇列），不是 commit 時；**錯誤路徑的分支也會更新**（見 8.1） | `brResult`、`phtQueue` |
| 方向預測需要 BTB 命中 | 是：條件分支不在 BTB 裡就當作不跳 | `updateHistory = btbHit && isCondBr` |

### 2.2 Decode 階段：修正與 RAS（`Decoder/DecodedBranchResolver.sv`）

- **非分支卻被預測成 taken**（4 bit tag 誤判造成）：在 decode 發現，flush 後面的指令、改回正確 PC。
- **`jal`**：decode 算出目標；如果 fetch 階段沒有猜對，在 decode 重導。
- **RAS 在 decode，不在 fetch**：4 格；`jal`/`jalr` 的 call 推入下一個 PC，`jalr` 的 return 彈出並在 decode 重導到該位址。所以 fetch 階段如果沒有從 BTB 猜到 return 的目標，每個 return 都會在 decode 多花幾個週期的空泡。
- **RAS 完全沒有還原**（已確認，見 8.2）：錯誤路徑上的 call/return 會把 RAS 弄亂。
- 序列化指令也在 decode 觸發後續 flush。

## 3. spec 對我們的要求

- gshare：**照 RSD 的索引方式**與表大小（RSD-matched 用）。
- TAGE：bimodal 基底表 + 數個 tagged 表，history 長度呈幾何級數；用參數和 gshare 切換。
- BTB（1024、partial tag）與 RAS（4 格）。
- 猜錯時還原 rename map、free list、**global history、RAS**（我們的 RAS 用整個快照，D-012）。
- 儲存量的定義：方向預測器各表的 bit 數（計數器、tag、useful bit），**逐表報告**。
- 歸因實驗：「TAGE 取代 gshare，相同儲存量」。選做：4 / 16 / 64 Kbit 下比較 TAGE 與 gshare。
- RSD gshare 的儲存量：2048 × 2 bit = **4 Kbit**。所以「相同儲存量的 TAGE」只有 4 Kbit，很小。

## 4. 可以贏 RSD 的地方（同樣 2-wide）

依「我推估的影響 / 成本」排，實際排序要等 M6 量過 RSD 的猜錯原因再定。

| # | RSD 的弱點 | 我們的改法 | 預估效益 | 成本 | 屬於 |
|---|-----------|-----------|---------|------|------|
| 1 | RAS 不還原，錯誤路徑會弄亂 | 整個快照還原（D-012，spec 本來就要求） | 中：遞迴、深呼叫鏈的 return 更準 | 低 | spec 要求，RSD-matched 也有 |
| 2 | return 要到 decode 才從 RAS 拿目標 | BTB 標記「這是 return」，在 **fetch** 就用 RAS 預測 | 中：每個 return 省幾個週期 | 低–中 | 改進項目 |
| 3 | 方向預測只用 10 bit history | TAGE（相同 4 Kbit，再試更大） | 視程式而定，CoreMark 類型通常有感 | 高 | spec 歸因項目 |
| 4 | 不在 BTB 的條件分支一律當不跳 | 在 decode 對 BTB miss 的條件分支再查一次 PHT，猜 taken 就在 decode 重導 | 低–中 | 中 | 改進項目 |
| 5 | BTB tag 只有 4 bit，誤命中 | tag 加寬（花 BRAM 寬度） | 低：誤命中在 decode 就被修正，代價小 | 低 | 改進項目 |
| 6 | 猜錯恢復要等 walk | checkpoint 一週期還原（D-008 之後的改進） | 中：每次猜錯省幾個週期 | 中–高 | 改進項目 |
| 7 | PHT 在執行時更新，可能被錯誤路徑汙染（待確認） | 改成 commit 時更新，或只用正確路徑的結果 | 低 | 低 | 改進項目 |
| 8 | 間接跳躍（非 return 的 `jalr`，如 switch 表、函式指標）只靠 BTB 上一次的目標 | ITTAGE 或用 history 索引的間接預測器 | 程式相關；Embench 部分可能有感 | 高 | spec 沒要求，選做 |
| 9 | 跨 line 抓取受限，taken 分支在第一格時第二格浪費 | 跨 line 抓取 | 與預測互相影響 | 中 | spec 歸因項目（取指） |

## 5. 策略建議：先打平，再贏

1. **RSD-matched 先做到和 RSD 同樣的預測行為**：相同的 BTB（4 bit tag、只在 taken 時寫入）、相同的 gshare 索引和 history 規則、相同的 PHT 初值。唯一刻意不同的是 RAS 會還原（spec 要求）。這樣 MPKI 應該接近 RSD，算是「打平」的基準。
2. 用計數器量出兩邊的條件分支、BTB、RAS 的 MPKI，確認真的打平；不平就是我們做錯了，先修。
3. 再一次開一個改進項目（上表 2、3、4、6…），每個都相對 RSD-matched 報 IPC 變化（歸因）。
4. TAGE 依 spec 先比相同 4 Kbit；有時間再比 16 / 64 Kbit。

## 6. TAGE 的設計重點（之後要決定的）

- 結構：一個 bimodal 基底表（不用 history）+ N 個 tagged 表，history 長度呈幾何級數（例如 5、15、44、130）。每格有：預測計數器（3 bit）、partial tag、useful bit。
- 預測：用「history 最長且 tag 命中」的那張表；都沒命中就用基底表。
- 更新：猜錯時在更長 history 的表配置新格（找 useful = 0 的）；useful bit 定期清除。
- 長 history 的推測更新與還原：用環形 history buffer + 「折疊 history」（把長 history 壓成索引寬度），猜錯時只要還原 buffer 指標。
- 4 Kbit 很小：要決定表的數量、每張大小、tag 寬度，讓總 bit 數 ≤ 4096，並逐表列出。

**2026-12-19：已經做進核心（`CoreConfig.Tage`，剛好 4096 bit）。** 配置、逐表的 bit 數和 CoreMark 結果在 [`m7-attribution.md`](../comparison/results/m7-attribution.md)。history 是直接帶著 44 bit 走、猜錯就整個還原，沒有用環形 buffer；假設一拍查完，時序還沒驗。

## 7. 要學生決定的（建議順序）

| # | 題目 | 選項 | Claude 建議 | **學生決定** |
|---|------|------|-------------|--------------|
| BP-1 | RSD-matched 的預測行為是否完全照 RSD（包含 4 bit tag、只在 taken 寫 BTB、decode 階段 RAS） | 完全照抄 / 部分改良 | 完全照抄，只有 RAS 還原例外（spec 要求） | 照抄（D-027） |
| BP-2 | 改進項目的優先順序 | 依上表 | 先量 RSD 的 MPKI（M6）再排 | 先量再排（D-028） |
| BP-3 | PHT 更新時機 | 執行時 / commit 時 | RSD-matched 照 RSD；改進設定先試 commit 時 | 先跟 RSD 相同，之後再說（D-029） |
| BP-4 | TAGE 的表數與 history 長度 | 4 Kbit 預算內配置 | 等 BP-1、BP-2 定了再細談 | **已定 4 Kbit 配置並在 RSD 試過（D-041）**：CM −14% / Dhry +2%；見 leaderboard |
| BP-5 | 間接跳躍預測 | 不做 / 做 | 先不做，選做 | 列為預計目標，但預期做不到（D-031） |

## 8. 已確認的 RSD 細節（2026-12-08 讀原始碼）

### 8.1 PHT / BTB 在「執行完」就更新，錯誤路徑的分支也會更新

- 更新來源是 `brResult`，由整數管線的 Writeback 級（`IntegerRegisterWriteStage.sv` 109–110 行）送出：只要分支**執行完、還沒被 flush**，就算有效。不等 commit。
- 所以：較老的分支還沒算出「我猜錯了」之前，錯誤路徑上已經執行完的較年輕分支，也會更新 PHT 和 BTB（汙染）。
- 另一個細節：寫回 PHT 的新值是「fetch 當時讀到的舊計數器值 ± 1」（`phtPrevValue` 跟著指令走），不是更新當下重新讀一次。同一個計數器短時間內被兩條分支更新時，後寫的會蓋掉前一次。
- 同時更新超過 1 個時，多的先排進 32 格佇列，之後空閒時再寫。
- 猜錯時 history 還原：條件分支 → 「該分支的 history 快照左移一位，補上實際方向」；跳躍指令 → 直接用快照。

### 8.2 RAS 完全沒有還原

- RAS（`Decoder/DecodedBranchResolver.sv` 35–60 行）只在 reset 時清空，平常只在 decode 完成時推入/彈出。模組沒有接任何 recovery 訊號。
- 所以錯誤路徑上被 decode 的 call / return 會永久改動 RAS，猜錯後也不會回復。
- 我們依 spec 必須還原（D-012 整個快照），這是 RSD-matched 和 RSD 唯一刻意不同的地方（D-027）。

### 8.3 `jal` / `jalr` 也會進 BTB

- BTB 在任何分支 **taken** 時寫入；`jal`、`jalr` 永遠 taken，所以都會進 BTB，存的是「上一次跳到哪」（目標低 13 bit）。
- 所以 fetch 階段對 return 的預測，其實是 BTB 記住的「上一次 return 回去的位址」。同一個函式被不同地方呼叫時，這個猜測常常錯，要等 decode 用 RAS 修正（多幾個週期空泡），而 RAS 本身又可能被錯誤路徑弄亂。
- 非 return 的 `jalr`（函式指標、switch 表）同樣只靠 BTB 的上一次目標，decode 不修正，要等執行完才知道對不對。

### 8.4 其他

- `Bimodal.sv` 只在未定義 `USE_GSHARE` 時使用；預設是 gshare（`BranchPredictor.sv`）。

### 8.5 對 D-027「照抄」的意思

照抄代表 RSD-matched 也要（每項對應第 9 節的弱點編號）：執行完就更新 PHT/BTB（含錯誤路徑汙染）、用 fetch 時的舊計數器值 ±1、`jal`/`jalr` 進 BTB、return 在 decode 由 RAS 修正。唯一例外是 RAS 在猜錯時還原。
上面每一個弱點都可以是之後的改進項目（第 4 節第 2、7 項），依 D-028 先量再排。

## 9. RSD 分支預測弱點清單（改進候選）

> 每項都是「RSD 的現況 = RSD-matched 照抄的行為（D-027）」。之後要改哪一項，先量（D-028），再記成新的 D-NNN，
> 並在下表「狀態」欄填上 D 編號。改進只放在非 RSD-matched 的設定，用參數開關，才能做歸因。
> 「量測方式」是判斷這項值不值得改的計數器（spec 要求的事件計數器多數已涵蓋）。

| 編號 | 弱點（RSD 現況） | 為什麼會掉效能 | 可能的改法 | 量測方式 | 狀態 |
|------|-----------------|---------------|-----------|---------|------|
| BPW-1 | PHT / BTB 在**執行完**就更新，錯誤路徑的分支也會更新 | 預測表被錯誤路徑教壞 | 改在 commit 時更新，或只接受正確路徑的結果 | 條件分支 MPKI：RSD-matched vs 改後 | **已試近似（D-037）**：猜錯當輪只讓 mispred 更新 + 丟佇列；CM **+1.1%**、Dhry ≈0。**勿預設疊在 BPW-6+7 上（D-038）**：疊加後 CM 掉到 +0.4%。見 `comparison/results/rsd-bpw1-no-wrongpath-update.md`、`rsd-bpw6-7-1-stack.md` |
| BPW-2 | PHT 寫回「fetch 時的舊值 ±1」，不重讀 | 同一格連續更新時互相覆蓋，計數器變化不正確 | 更新時重讀計數器（read-modify-write） | 條件分支 MPKI | **已試（D-039）**：CM **+0.72%**、Dhry ≈0；次於 BPW-6+7 / BPW-1。見 `comparison/results/rsd-bpw2-pht-rmw.md` |
| BPW-3 | BTB tag 只有 4 bit | 誤判命中，把非分支當成分支，要在 decode flush | tag 加寬 | decode 階段 flush 次數（新增計數器） | **已在 RSD 上試 tag 4→8（D-033）**：CoreMark/Dhrystone **無增益**；MyCPU 低優先。見 `comparison/results/rsd-bpw3-btb-tag8.md` |
| BPW-4 | BTB 只在 taken 時寫入；不在 BTB 的條件分支一律猜不跳 | 第一次跳之前都會猜錯；被擠出 BTB 後又要重新學 | decode 再查 PHT／或 not-taken 也配置 BTB | 「BTB miss 且實際 taken」次數 | **已試 BTB alloc-on-NT（D-036）**：**CM −4.7%**（弱 taken 初值）；勿單獨用。見 `comparison/results/rsd-bpw4-btb-alloc-nt.md` |
| BPW-5 | BTB 只存目標低 13 bit，高位借用目前 PC | 跳超過 8 KiB 範圍會猜錯目標（小程式通常不會發生） | 存完整目標 | BTB 目標錯誤次數 | 待量（照抄），預期影響小 |
| BPW-6 | return 在 fetch 只能用 BTB 的「上一次目標」，要到 **decode** 才用 RAS 修正 | 同一函式被多處呼叫時，每個 return 多幾個週期空泡 | BTB 標記「這是 return」，在 **fetch** 就用 RAS 預測 | RAS 相關的 decode 重導次數、return MPKI | **已與 BPW-7 合測（D-035）**：CoreMark +1.2%、Dhrystone +1.9%、Dhry br@decode −38%；MyCPU 高優先改進。見 `comparison/results/rsd-bpw6-7-fetch-ras.md` |
| BPW-7 | RAS 猜錯時**不還原** | 錯誤路徑的 call/return 永久弄亂 RAS | 快照還原 | return MPKI | **RSD-matched 仍要做**（spec，D-012、D-027）。已在 RSD 上實驗（D-034）：CoreMark **+0.8%**、Dhrystone **−4%** — 還原不是免費 IPC；見 `comparison/results/rsd-bpw7-ras-restore.md` |
| BPW-8 | 只有 10 bit global history 的 gshare | 長距離相關的分支猜不準 | TAGE（相同 4 Kbit，再試更大） | 條件分支 MPKI | **已試 4 Kbit TinyTAGE（D-041）**：CM **−14%**、Dhry +2%；同容量打不過 gshare。見 `comparison/results/rsd-bpw8-tage4k.md` |
| BPW-9 | 非 return 的 `jalr`（函式指標、switch）只靠 BTB 上一次目標 | 多目標的間接跳躍常猜錯，要等執行完才發現 | 間接預測器（ITTAGE 等） | 間接跳躍 MPKI（新增計數器） | 預計目標，預期做不到（D-031） |
| BPW-10 | 猜錯恢復要做 ROB walk | 每次猜錯多等 walk 的週期 | rename map checkpoint | 猜錯懲罰週期（spec 要求量） | 改進項目（D-008 先 walk） |

**之後修改的流程**：挑一個 BPW 編號 → 確認量測結果 → 在學生同意後記 D-NNN → 加參數實作 → 相對 RSD-matched 報 IPC 與 MPKI 變化。

## 10. MyCPU 改進優先序（已收斂，D-042 固定延遲）

> 來源：[`comparison/results/rsd-bp-experiments-leaderboard.md`](../comparison/results/rsd-bp-experiments-leaderboard.md)。  
> 在 RSD 上改 RTL 當 proxy；MyCPU 實作時用參數開關做歸因，不要預設全開。

| 優先 | 做什麼 | 依據 |
|------|--------|------|
| **P0（RSD-matched）** | gshare/BTB 行為照抄 RSD；**RAS 猜錯還原**（spec / D-012） | D-027；BPW-7 單獨近乎持平 |
| **P1（第一個贏分項）** | **fetch-time RAS + restore**（BPW-6+7） | fixed-lat #1：CM **+0.74%** / Dhry **+2.10%**；CM×10 **+0.73%** |
| **P2（可選）** | 正確路徑才更新 PHT/BTB（BPW-1） | 單獨小幅正；**不要**預設疊在 P1 上（D-038） |
| **不做為 IPC 贏分** | BPW-2 RMW、BPW-3 tag8、BPW-4 alloc-NT、BPW-8 4 Kbit TAGE | 零增益或明顯退步（D-042） |
| **spec 歸因仍要做** | 同儲存量 TAGE vs gshare（可另開更大預算） | D-041 4 Kbit 已輸；報告用，不是預設開啟 |
| **低優先 / 選做** | BPW-5 完整目標、BPW-9 間接預測、BPW-10 checkpoint 恢復 | 先量 MPKI 再動 |

**一句話：** matched 打平 → 開 fetch RAS+restore → 可選 solo BPW-1 → TAGE 只為歸因 / 再調參，不當預設贏分路徑。

> **D-045：** CM×10 後 TinyTAGE 仍 **−15.3%**（比 1-iter 更差）→ 不當 IPC 贏分，但 **spec 歸因仍要做** / 可再調參。  
> **D-044：** 宣稱 IPC 贏分前，差異須大於 layout pad-noise floor（~±2%）。  
> **D-046：** Embench 已有 freeze 基準（int geo 0.825 / soft 0.587）；BPW-6+7 Embench A/B geo **+1.6%**（未過雜訊檻），但 **slre +11%** → 方向仍值得做。
