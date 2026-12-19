# 架構草案（討論用）

> 狀態：**討論稿；第 6 節 A–I 已由學生於 2026-12-08 決定（D-007 至 D-016；除法細節見 D-017）**。  
> 流程「等 Lab T4 再 M1」為 **[D-018](../decision.md)**（曾誤用 D-007 號，已改）。  
> 2026-12-08 由 Claude Code 依 spec 與 RSD v1.2.0 整理；Cursor 同步 §4「已決定」與 decision 編號。  
> 本文的「建議」是 AI 提案；學生決定以 `decision.md` 為準。HackMD 開發日誌最後用英文。

## 0. 先回答：要不要做分支預測？

**要，而且是 spec 規定的。** 要做：

- **gshare**（照 RSD `Gshare.sv` 的索引方式，2048 個 2-bit counter、10 bit global history）
- **TAGE**（bimodal 基底表 + 數個 tagged 表，history 長度呈幾何級數），用參數和 gshare 切換
- **BTB**（1024 entries，partial tag）和 **RAS**（4 entries）
- 猜錯時要還原所有推測狀態：rename map、free list、global history、RAS

RSD-matched 只需要 gshare；TAGE 是之後「贏過 RSD」的歸因實驗之一。所以順序是先 gshare，TAGE 晚點做。

## 1. 名詞對照（課本 ↔ RSD ↔ 本專案）

| 你說的 | 課本常見名稱 | RSD 原始碼裡的名字 | 本專案建議名稱 |
|--------|--------------|--------------------|----------------|
| RAT | Register Alias Table / rename map | `RMT`（Register Map Table）+ `RetirementRMT` | `RenameMap` + `CommitMap` |
| ROB | Reorder Buffer | `ActiveList` | `Rob` |
| RS | Reservation Station / Issue Queue | `IssueQueue` + `Scheduler`（`WakeupLogic`、`SelectLogic`、`ProducerMatrix`） | `IssueQueue` |
| LSQ | Load/Store Queue | `LoadQueue` + `StoreQueue` + `StoreCommitter` | `LoadQueue` / `StoreQueue` |
| Free list | Free list | `RenameLogic` 內部 | `FreeList` |
| PRF | Physical Register File | `RegisterFile`（64 個） | `Prf` |

**RS 和 IQ 的差別要先講清楚**，因為它決定資料怎麼走：

- **Tomasulo 式 RS**：指令進 RS 時把運算元的「值」一起抄進來，等別人廣播結果再補。RS 裡存資料。
- **現代 IQ（RSD 用的）**：IQ 只存「我等哪幾個實體暫存器編號」，被選中發射後才去 PRF 讀值。IQ 裡不存資料，比較省面積，也是 spec 要求的 PRF 架構比較自然的搭配。

用組合語言比喻：rename 就像你寫 HW2 時把 `t0` 換成「這一輪用的那一個暫存器」，避免後面的指令誤用舊值；PRF 就是一個比 32 個更大的暫存器池。

## 2. 整體架構圖

> 這一節是現在的核心，依 RTL 和 [`09-module-spec.md`](09-module-spec.md) 更新（2026-12-19，Claude Code）。RTL 的結構改了，就在同一個 commit 更新這裡。
> 每張圖有兩種畫法：方塊圖（`docs/img/`，由 `scripts/draw-arch.py` 產生）和流程圖（mermaid，恢復路徑也畫在裡面）。

### 2.1 現在的核心（`CoreConfig.RsdMatched`）

![現在的核心](img/arch-current.svg)

```mermaid
flowchart LR
  subgraph FE["前端 (in-order)，每拍 2 條"]
    NP["NP：下一個 PC"] --> F["IF：取指<br/>gshare 2048 + BTB 1024"]
    F --> PD["PD：解碼"]
    PD --> ID["ID：RAS 4<br/>修正跳躍目標"]
    ID --> R["RN：Rename<br/>RenameMap + FreeList"]
    R --> DS["DS：Dispatch"]
  end

  subgraph BE["後端 (out-of-order)，每拍最多發射 5 條"]
    DS --> IQ["SC：IssueQueue 16<br/>wakeup + select"]
    IQ --> RR["IS → RR<br/>PRF 64 + bypass"]
    RQ["ReplayQueue 20"] -- "優先於 IQ" --> RR
    RR --> ALU0["ALU 0"]
    RR --> ALU1["ALU 1"]
    RR --> CX["Complex<br/>MUL 3 拍 / DIV 提早結束"]
    RR --> LD["Load pipe<br/>也做 CSR / fence"]
    RR --> ST["Store pipe"]
    ALU0 --> WB["WB：寫 PRF"]
    ALU1 --> WB
    CX --> WB
    LD --> WB
  end

  subgraph MEM["記憶體"]
    LD <--> LQ["LoadQueue 16"]
    ST -- "位址 + 資料" --> SQ["StoreQueue 16"]
    SQ -- "store-to-load forwarding" --> LD
    LD <--> DC["D$ 4KiB 2-way WB<br/>2 MSHR, non-blocking"]
    SQ -- "commit 後寫入" --> DC
    MDP["記憶體相依預測表 1024"]
  end

  R -- "配置" --> ROB["ROB 64"]
  WB -- "完成" --> ROB
  ST -- "完成" --> ROB
  ROB --> CM["CM：Commit 2-wide<br/>CommitMap / CSR / 例外"]
  IC["I$ 4KiB 2-way"] --> F
  IC <--> BUS["64-bit 主記憶體<br/>固定延遲"]
  DC <--> BUS
  LQ <--> DEV["UART / CLINT / SimCtrl<br/>load 只在 ROB head，store 在 commit 後"]
  SQ --> DEV

  IQ -. "select 時依延遲提早喚醒（D-019）" .-> IQ
  LD -. "D$ miss → 拿到無效資料的指令（D-087）" .-> RQ
  MDP -. "RN 讀：這個 load 要不要等" .-> R
  LQ -. "順序違規 → 記住這個 load" .-> MDP
  LQ -. "順序違規 → 從該 load flush（D-015）" .-> ROB
  ID -. "跳躍目標錯 → 重新取指" .-> NP
  WB -. "分支猜錯 → 重導 PC + 還原歷史 / RAS" .-> NP
  WB -. "分支猜錯 → 清掉較新的指令" .-> ROB
  ROB -. "ROB walk → 還原 RenameMap + FreeList（D-008）" .-> R
  CM -. "例外 / 中斷 → 重導 PC" .-> NP
```

- 相依指令最快隔幾拍發射：ALU 1、load hit 3、mul 5。bypass 來源是 int 的 EX、WB 和 mem 的 MA、WB，乘除沒有（[D-020](../decision.md)）。
- 預測會撞到較舊 store 的 load（`mdpWait`）先發射，再留在 LoadQueue 等；資料回來才喚醒後面的指令。RSD 不一樣，見 [`embench-gap.md`](../comparison/results/embench-gap.md) 的 crc32。

圖上三條容易看混的路徑：

- **寫入 store 資料**（Store pipe → StoreQueue）和 **store-to-load forwarding**（StoreQueue → Load pipe）是兩件事：
  前者是 store 把位址和資料放進佇列，後者是較新的 load 直接拿還沒寫進 D$ 的資料。
- **推測喚醒和 replay 是一對**：IQ 先假設 load 會 hit 就喚醒相依指令（D-019）。D$ miss 時，資料帶著「無效」
  標記往下傳，只有拿到無效資料的指令（和它們的相依指令）進 ReplayQueue 重送（D-087）。
- **分支猜錯要還原的不只 PC**：分支歷史和 RAS 用快照還原，RenameMap 和 FreeList 用 ROB walk 還原（D-008，不是 checkpoint）。

出錯時怎麼恢復：

| 發生什麼 | 在哪裡發現 | 清掉什麼 | 怎麼還原 |
|---|---|---|---|
| 跳躍目標錯（`jal`、`ret`、BTB 誤中） | ID | IF、PD、ID | NP 用正確的目標重新取指 |
| 分支猜錯 | int 的 WB，下一拍動作 | 比它新的全部 | 分支歷史、RAS 用快照；RenameMap、FreeList 用 ROB walk，每拍退 2 條 |
| 順序違規（store 撞到已經拿到資料的較新 load） | store 的 MT，下一拍動作 | 從那個 load 開始 | 同分支猜錯；相依預測表記住這個 load 的 PC |
| load D$ miss | load 的 MT | 不清 | 拿到無效資料的相依指令進 ReplayQueue，之後重新發射 |
| 例外 | ROB head | 全部 | 跳到 `mtvec`，ROB walk |
| 中斷 | 停止取指，等管線空 | 沒有東西要清 | 跳到 `mtvec` |

- CSR、`mret`、`wfi`、`fence` 在 RN 單獨走，等 ROB 和 StoreQueue 空了，後面的才繼續（[D-090](../decision.md)）。
- 和 RSD 故意不同的地方：CAM 喚醒（D-009）、猜錯時還原 RAS（D-012）、violation 從 load 開始清（D-015）。完整清單在 [`02-rsd-matched-params.md`](02-rsd-matched-params.md)。

純文字版（HackMD 或不支援 mermaid 時用）：

```text
 [NP: next PC]
        |
     [IF: gshare, BTB] <-- I$ (4KiB, 2-way, 8B line)
        |
     [PD: decode] -> [ID: RAS, jump target fix]
        |
     [RN: rename] -- RenameMap / FreeList; allocates ROB, LQ, SQ
        |
    [DS] -----------------------> ROB (64) ---------> [Commit x2] -> CommitMap, CSR, devices
        |          \                ^                      |
        v           +-> LQ(16)/SQ(16)                       +-- trap / ordering violation -> flush, redirect NP
   IssueQueue (16)  <--- wakeup tags ---+
        | select                         |
     [RegRead] <- PRF (64)               |
        |                                |
  +-----+------+-------+--------+------+ |
  ALU0  ALU1  Complex  Load     Store    |
  |     |     MUL/DIV  |  ^      |       |
  +-----+-----+--------+  |      |       |
        [Writeback] ------+------+-------+
                          D$ (4KiB, 2-way, WB, 2 MSHR) <-> 64-bit memory

 Mispredict (from Writeback): flush younger, redirect NP, restore GH + RAS, ROB walk -> RenameMap + FreeList
 D$ miss: uops that received invalid data -> ReplayQueue (20) -> issued again
 Store pipe -> SQ: write address + data;  SQ -> Load pipe: store-to-load forwarding
```

### 2.2 M7：在上面加的東西

①～④ 都已經做好，用設定切換（`CoreConfig.Tage`、`CrossLine`、`Width4`、`Window`）；其他都還沒放進核心。**綠色**是規格要求的歸因項目，一定要量。**黃色虛線**是已經記下來的候選，要做哪些由學生決定，記在 `decision.md`。

![M7 要加上去的東西](img/arch-m7.svg)

```mermaid
flowchart LR
  subgraph FE["前端 (in-order)，每拍 2 條"]
    NP["NP：下一個 PC"] --> F["IF：取指<br/>gshare + BTB 1024"]
    F --> PD["PD：解碼"]
    PD --> ID["ID：RAS 4<br/>修正跳躍目標"]
    ID --> R["RN：Rename<br/>RenameMap + FreeList"]
    R --> DS["DS：Dispatch"]
  end

  subgraph BE["後端 (out-of-order)，每拍最多發射 5 條"]
    DS --> IQ["SC：IssueQueue 16<br/>wakeup + select"]
    IQ --> RR["IS → RR<br/>PRF 64 + bypass"]
    RQ["ReplayQueue 20"] -- "優先於 IQ" --> RR
    RR --> ALU0["ALU 0"]
    RR --> ALU1["ALU 1"]
    RR --> CX["Complex<br/>MUL 3 拍 / DIV 提早結束"]
    RR --> LD["Load pipe<br/>也做 CSR / fence"]
    RR --> ST["Store pipe"]
    ALU0 --> WB["WB：寫 PRF"]
    ALU1 --> WB
    CX --> WB
    LD --> WB
  end

  subgraph MEM["記憶體"]
    LD <--> LQ["LoadQueue 16"]
    ST -- "位址 + 資料" --> SQ["StoreQueue 16"]
    SQ -- "store-to-load forwarding" --> LD
    LD <--> DC["D$ 4KiB 2-way WB<br/>2 MSHR, non-blocking"]
    SQ -- "commit 後寫入" --> DC
    MDP["記憶體相依預測表 1024"]
  end

  R -- "配置" --> ROB["ROB 64"]
  WB -- "完成" --> ROB
  ST -- "完成" --> ROB
  ROB --> CM["CM：Commit 2-wide<br/>CommitMap / CSR / 例外"]
  IC["I$ 4KiB 2-way"] --> F
  IC <--> BUS["64-bit 主記憶體<br/>固定延遲"]
  DC <--> BUS

  T1["① TAGE<br/>取代 gshare，同樣 4096 bit"] ==> F
  T2["② 跨 line 取指"] ==> F
  T3["③ 加寬<br/>取指 / rename / 退休"] ==> F & R & CM
  T4["④ 加大視窗<br/>ROB / IQ / LQ / SQ / PRF"] ==> ROB & IQ & LQ & SQ & RR
  I3["I-3 取指階段的 RAS"] -.-> F
  I18["I-18 前端 queue"] -.-> R
  I17["I-17 checkpoint 還原"] -.-> R
  I10["I-10 最舊優先<br/>學生手寫"] -.-> IQ
  I22["I-22 等 store 發射就放行 load"] -.-> IQ
  I5["I-5 PRF 約 96"] -.-> RR
  I11["I-11 乘除 bypass"] -.-> CX
  I20["I-20 miss 資料回來就重讀"] -.-> DC
  I7["I-7 store sets"] -.-> MDP

  classDef must fill:#c8e6c9,stroke:#2e7d32,stroke-width:3px,color:#111
  classDef cand fill:#fff3c4,stroke:#b7791f,stroke-dasharray:5 4,color:#111
  class T1,T2,T3,T4 must
  class I3,I18,I17,I10,I5,I11,I20,I7,I22 cand
```

| 標號 | 加什麼 | 狀態 | 已知的數字 |
|---|---|---|---|
| ① | TAGE | 規格要求 | **我們的核心上：CoreMark +14.8%**（三種擺放平均，假設一拍查完，[結果](../comparison/results/m7-attribution.md)）。在 RSD 上試：CoreMark×10 +13.8%，Dhrystone −4.9%（D-048） |
| ② | 跨 line 取指 | 規格要求 | **已做（`CoreConfig.CrossLine`，一次最多 2 條 line）：CoreMark 單獨加 -0.5%，加在 TAGE 上 +1.2%**（[結果](../comparison/results/m7-attribution.md)） |
| ③ | 加寬到 4（取指、rename、退役；整數 ALU 3 或 4 個，D-112） | 規格要求 | **已做（`CoreConfig.Width4`）：CoreMark 單獨加 −0.9%；加在 TAGE 上是 1.213，4 個 ALU 1.223（比 RSD 高 32%）**（[結果](../comparison/results/m7-attribution.md)） |
| ④ | 加大視窗（ROB 128、IQ 32、LQ/SQ 32、暫存器 128，D-110） | 規格要求 | **已做（`CoreConfig.Window`）：CoreMark −11.7%，因為猜錯後 IQ 回收空格要兩倍時間；回收加快一倍（`WindowRet4`）後 −0.8%**（[結果](../comparison/results/m7-attribution.md)） |
| I-3 | 取指階段的 RAS + 還原 | 候選 | 在 RSD 上試：CoreMark×10 +0.7%，Dhrystone +2.1%（`08-branch-prediction.md`） |
| I-5 | PRF 約 96 | 候選（D-074 註記） | 沒有量過 |
| I-7 | store sets | 候選 | 沒有量過 |
| I-10 | 最舊優先挑選 | 保留給學生手寫（D-023、D-086） | 沒有量過 |
| I-11 | 乘除 bypass | 候選（D-020，有時間才做） | 沒有量過 |
| I-17 | checkpoint 還原 | 候選 | 沒有量過 |
| I-18 | 前端 queue | 候選 | 沒有量過 |
| I-20 | miss 資料回來就重讀 | 候選 | 每次 miss 少 4 拍（延遲測試推算） |
| I-22 | 預測會撞的 load 等 store 發射就放行（RSD 的規則） | 候選（D-106），修改檔已有，沒放進核心 | crc32 −6.3%、ud −1.1%、Dhrystone 0、CoreMark +1.0% 週期（單一擺放） |

圖上只放會改到這張圖的候選。其他想法（I-1、I-2、I-8、I-9、I-12～I-16、I-19、I-21）在 [`10-ideas.md`](10-ideas.md)。

每一項先單獨加在 `RsdMatched` 上量，再量合在一起的效果。設定只看 CoreMark 選，選定並 commit 之後才跑 Dhrystone 和 Embench（[D-103、D-105](../decision.md)）。

## 3. 管線階段（照 RSD 切，深度之後是參數）

> 這是 12-08 的草案。現在實際的階段是 NP、IF、PD、ID、RN、DS、SC、IS、RR、EX…，見 [`09-module-spec.md`](09-module-spec.md) 第 1 節。

| # | 階段 | 做什麼 | RSD 對應 |
|---|------|--------|----------|
| 1 | NextPC | 用 BTB / 預測器 / RAS 算下一個 PC | `NextPCStage` |
| 2 | Fetch | 讀 I$；RSD-matched 不跨 line（8B line 從第二個 word 開始只拿到 1 條） | `FetchStage` |
| 3 | Decode | 解碼；CSR、`fence.i`、`mret`、`wfi` 標成「要在 ROB head 才做」 | `PreDecode` + `Decode` |
| 4 | Rename | 查 RenameMap、從 FreeList 拿新實體暫存器，處理同一組內的相依；在 ROB、LQ/SQ 配置 entry。任一個（含 IQ）滿了就停 | `RenameStage` |
| 5 | Dispatch | 寫進 IQ，不會停 | `DispatchStage` |
| 6 | Schedule | IQ wakeup + select | `ScheduleStage` |
| 7 | Issue / RegRead | 讀 PRF，加 bypass | `*IssueStage` + `*RegisterReadStage` |
| 8 | Execute | ALU / MUL / DIV / AGU + D$ | `*ExecutionStage`、`MemoryAccessStage` |
| 9 | Writeback | 寫 PRF、標 ROB 完成、分支在這裡判斷有沒有猜錯 | `*RegisterWriteStage` |
| 10 | Commit | 依序退休，處理例外、CSR、裝置、store 放行 | `CommitStage` |

跟 T4 五級管線比：T4 的 ID 拆成 Decode + Rename + Dispatch，EX 前面多了 Schedule 和 RegRead，WB 之後多了 Commit。

## 4. 各子系統：演算法選項與建議

每項的格式：**做什麼 → 選項 → RSD 怎麼做 → 建議 → 待決定**。

### 4.1 分支預測（NextPC）

- 做什麼：在 Fetch 之前就猜下一個 PC，不用等分支算完。
- 選項：方向預測 gshare / TAGE（spec 規定兩個都要）；BTB 用 partial tag；RAS 遇 `jal ra` push、`jalr` 回傳 pop。
- RSD：gshare `PC xor history` 索引，history 在 Fetch 時就推測更新，猜錯時從管線裡帶著的 history 還原。
- 建議：先做 gshare + BTB + RAS，完全照 RSD 的索引；TAGE 等 M7。
- 方向／BTB 等：spec 已定。**RAS 還原已決定：整個快照（[D-012](../decision.md)）。**

### 4.2 Rename：RenameMap + FreeList + PRF

- 做什麼：把 32 個架構暫存器對應到 64 個實體暫存器，消掉 WAR / WAW 假相依。
- 選項：(a) **統一 PRF**（MIPS R10000、RSD）；(b) **ROB 存結果**（Intel P6），commit 時再抄回架構暫存器。
- RSD：(a)，`pscalar_num = 64`。
- 建議：**(a)**。RSD-matched 的參數表就是「64 個實體暫存器」，選 (b) 這格會對不上。
- **已決定：統一 PRF（[D-007](../decision.md)）。**

### 4.3 猜錯 / 例外的恢復

- 做什麼：分支猜錯時，把 RenameMap、FreeList、history、RAS 回到那條分支當下的樣子。
- 選項：
  - (a) **ROB walk**：從 ROB 尾巴往回走到分支，逐條把 RenameMap 改回去、把實體暫存器還給 FreeList。每週期走幾條，猜錯越晚發現越慢。
  - (b) **從 CommitMap 複製**：等猜錯的分支走到 ROB head，再把 commit 版本的 map 整個抄回來。簡單，但要等。
  - (c) **Checkpoint**：每條分支在 rename 時拍一張 RenameMap 快照，猜錯一個週期就還原；快照用完時就要停 rename，或退回 (a)。
- RSD：預設 (a) walk（`RECOVERY_FROM_RRMT = FALSE`），另一個選項是 (b)。
- 建議：**先做 (a)**，跟 RSD 一樣，RSD-matched 才公平；之後若懲罰太大，把 (c) 當成「贏 RSD」的改進項目之一，並量出懲罰週期數（spec 要求）。
- **已決定：先 ROB walk（[D-008](../decision.md)）。** M2 前補 ADR；細節見 §6.1 (1)。

### 4.4 ROB（Active List）

- 做什麼：記住程式順序，讓指令亂序執行、依序退休。
- 內容：每條指令一格，存 PC、目的地的新舊實體暫存器、是否完成、例外資訊、是不是分支 / store / CSR / 裝置存取。
- 規則（spec）：同一週期兩個 commit slot 中第二條出例外，只退休第一條；`ecall` / `ebreak` / 出錯的指令不退休；CSR、`mret`、`wfi` 等到 ROB head 才執行，後面的都不能先做。
- 建議：環形佇列，64 格，commit 寬度參數化。
- 待決定：無大選項。

### 4.5 Issue Queue（你說的 RS）：wakeup + select

- 做什麼：存還在等運算元的指令；運算元好了就「醒來」，每週期選出可以發射的。
- 選項：
  - wakeup：(a) **CAM tag 比對**（每格比對廣播的實體暫存器編號，課本做法）；(b) **相依矩陣**（RSD 的 `ProducerMatrix`，每格記「我等哪幾格」，用 bit 運算）。
  - IQ 組織：(a) **統一 IQ**，所有種類的指令放同一個 16 格的 IQ；(b) 每種執行單元各一個 IQ。
  - select：最舊優先（age-based）或位置優先。
- RSD：統一 16 格 IQ，相依矩陣 wakeup。
- 建議：**統一 IQ（照 RSD，參數表才對得上）＋ CAM tag 比對**。CAM 比較好懂、Chisel 寫起來直觀；之後若時序不好再換矩陣。select 用最舊優先。
- **已決定：CAM wakeup（[D-009](../decision.md)）、最舊優先 select（[D-010](../decision.md)）。** 與 RSD 矩陣 wakeup 的差異記入 `docs/02-rsd-matched-params.md`。

### 4.6 Load 推測喚醒與 replay

- 做什麼：load 發射時先假設 D$ 會 hit，提早叫醒用它結果的指令；若 miss，這些指令已經被發出去了，要「重來」。
- 選項：(a) **selective replay**：只重放真正依賴這個 load 的指令（含依賴的依賴）；(b) **squash 全部**：把 load 之後發射的指令都重放。
- RSD：20 格的 replay queue。原始碼裡結果帶一個 valid bit，只有拿到無效資料的指令會進 replay queue，接近 (a)；原本這裡寫 RSD 是 (b)，是錯的。
- ~~已決定：全部重放（[D-011](../decision.md)）。~~ **改為照 RSD 原始碼（[D-087](../decision.md)）**，時序見 [ADR-0006](decisions/ADR-0006-backend-stages-valid-bit-replay.md)。replay 次數按原因計數（spec 要求）。

### 4.7 執行單元

- RSD-matched：2 個整數 ALU、1 個 complex（乘除）、1 個 load、1 個 store。
- 乘法：管線化乘法器（spec）。除法：沿用 T2 的迭代除法器，加 valid/ready handshake。
- 分支在 ALU 算出結果，猜錯就通知恢復。
- **已決定：乘法 3 級（[D-013](../decision.md)）。** 除法固定 32 vs 提早結束 → **[D-017](../decision.md) Open，M4 再定**；排程不假設固定除法延遲。

### 4.8 LSQ 與記憶體相依

- 做什麼：
  - Store 不能在 commit 前寫進 D$（可能是錯的路徑），先放 SQ。
  - Load 要先看 SQ 裡有沒有比它舊、位址重疊的 store，有就直接拿資料（**forwarding**，要逐 byte，包含部分重疊）。
  - Load 可以比「位址還不知道的舊 store」先跑；之後 store 算出位址，發現撞到已經跑掉的新 load，就是**順序違規**，要從那個 load 重來。
  - 為了少撞，用**記憶體相依預測表**記住「哪個 load PC 曾經撞過」，下次讓它等。
- 選項：預測表用 RSD 式（1024 格，以 load PC 索引，細節待讀 `MemoryDependencyPredictor.sv`）或 store sets（spec 列為選做）。
- RSD：前者；store commit 後由 `StoreCommitter` 每週期寫一個進 D$。
- 建議：照 RSD。
- **已決定：違規從 load 重來（[D-015](../decision.md)）。** 其餘細項見 §6.1 (2)。

### 4.9 Cache 與記憶體

- I$：4 KiB、2-way、8 B line、NRU、一次只處理一個 miss。
- D$：4 KiB、2-way、write-back、tree-LRU、2 個 MSHR、non-blocking。
- 匯流排：每次 64 bit，固定延遲（和 RSD 設一樣）。
- 裝置（UART、CLINT、SimCtrl）：不經 cache，只在 ROB head 依序做，永不推測。
- **還要定（M6）：** 固定延遲是幾個週期（與 RSD 一起定）。前端深度已定照 RSD（[D-016](../decision.md)）。

### 4.10 `fence.i`

- 做法：D$ 的髒資料寫回（或讓 I$ 看得到），I$ 全部無效，後面的指令重新抓。
- 在 ROB head 才執行，和 CSR 同一類處理。

### 4.11 分析用的硬體

- Kanata log（和 RSD 同格式，用 Konata 看）。
- 週期分類：沒有 commit 的週期剛好歸到一類（I$ miss、D$ miss、ROB 滿、IQ 滿……），依固定優先順序。
- 事件計數器：replay、各種猜錯、cache miss、forwarding 次數等。

## 5. 設定（Scala 參數）

| 名稱 | 用途 |
|------|------|
| `RsdMatched` | 和 RSD 預設對比的基準（上面列的數字） |
| `BestIpc` | 掃參數後最好的組合 |
| 單一變因 | TAGE、跨 line fetch、加寬、加大視窗，各自相對 `RsdMatched` |

## 6. 待決定清單（請學生選，選完寫進 `decision.md`）

| # | 題目 | 選項 | Claude 建議 | **學生決定** |
|---|------|------|-------------|--------------|
| A | 暫存器架構 | 統一 PRF / ROB 存結果 | 統一 PRF | 統一 PRF（D-007） |
| B | 猜錯恢復 | ROB walk / CommitMap 複製 / checkpoint | ROB walk，之後加 checkpoint 當改進 | 先 ROB walk（D-008） |
| C | IQ wakeup | CAM tag / 相依矩陣 | CAM tag | CAM（D-009） |
| D | IQ select | 最舊優先 / 位置優先 | 最舊優先 | 最舊優先（D-010）→ **改為參數（D-023）**：RSD-matched 用 RSD 的位置式交錯選擇（`InterleavedPicker`），最舊優先（年齡矩陣，D-022）列為改進項目 |
| E | Load replay | selective / squash 全部 | squash 全部 | ~~全部重放（D-011）~~ → 只重放拿到無效資料的指令（D-087） |
| F | RAS 還原 | 存 top pointer / 整個快照 | 存 top pointer + 頂端一格 | **整個快照**（D-012） |
| G | 乘法器 / 除法器 | 乘法 2 / 3 級；除法固定 32 次 / 提早結束 | 乘法 3 級 | 乘法 3 級（D-013，RSD 也是 3）；除法傾向對齊、提早結束（D-014），但 MyCPU 現在是固定 32 次，延到 M4 再定（D-017）；RSD 的 `QuickDivider` 是提早結束 |
| H | 違規恢復粒度 | 從 load 重來 / 從 store 後全部重來 | 從 load 重來 | 從 load 重來（D-015） |
| I | 前端深度 | 照上表 10 級 / 更淺 | 照 RSD | 照 RSD（D-016） |

## 6.1 要特別注意的架構大問題

(1)–(3) 由學生 2026-12-08 提出；(4)–(6) 由 Claude Code 補充、學生同意加入。每個都列出：問題是什麼、spec 怎麼要求、目前決定涵蓋了哪些、還沒解決的部分。

### (1) 打斷與 flush（中斷、例外、分支猜錯）

- 問題：亂序執行時，很多「年輕」指令已經跑到一半，甚至已經寫進 PRF。出事時要決定哪些留、哪些丟，丟的要把所有推測狀態清乾淨，而且每個地方的「丟到哪裡為止」要一致。
- 來源分三種，處理時機不同：
  - **分支猜錯**：在 Writeback 就知道，要馬上 flush 比它年輕的指令、重新導向 NextPC（不等 commit）。
  - **例外**（非法指令、對齊錯、`ecall`、`ebreak`）：先記在 ROB，等到 ROB head 才處理，確保比它老的都已退休（精確例外）。
  - **中斷**（timer、外部）：在 commit 邊界插入，同一週期兩個 slot 之間也可以（spec：較老的退休、較年輕的不退休）。做法照 RSD：有中斷就停止抓指令，等 pipeline 全空再跳，`mepc` 是當時 fetch 的 PC（[ADR-0009](decisions/ADR-0009-interrupts.md)）。
- 要清掉的狀態：前端各級、IQ、執行中的指令（含除法器）、LQ/SQ 未 commit 的部分、ROB 尾端、RenameMap / FreeList（D-008 walk 還原）、global history、RAS（D-012 整個快照）、MSHR 裡錯誤路徑的 load。
- 已決定：D-008（ROB walk）、D-012（RAS 快照）。
- 還要定：
  - 所有模組用同一種「flush 範圍」表示法（例如 ROB index + 年齡比較），RSD 用 ActiveList 指標配 `SelectiveFlushDetector`。
  - walk 進行中又來一個更老的猜錯怎麼辦（巢狀猜錯，spec 有指定測試）。
  - 已送出的 D$ miss 被 flush 後，MSHR 回來的資料要丟掉。
  - `mepc` / `mcause` / `mtval` 和 `minstret` 規則照 T3。

### (2) 記憶體位址相依（memory disambiguation）

- 問題：暫存器相依在 rename 時就看得出來，記憶體相依要等位址算出來才知道。load 若等所有較老 store 的位址都知道才跑，會很慢；先跑又可能讀到舊資料。
- spec 要求：load 可以比位址未知的較老 store 先跑；store 算出位址後要檢查已經跑掉的較年輕 load，撞到就是順序違規、要恢復；要有 RSD 式相依預測表；forwarding 要逐 byte，含部分重疊和多個較老 store。
- 已決定：D-015（違規從 load 重來）。
- 還要定：
  - 部分重疊時，資料一部分在 SQ、一部分在 D$ 怎麼組合（逐 byte 選最年輕的較老 store，沒有的 byte 從 D$ 拿）。
  - 預測表什麼時候清除（RSD 的做法要讀 `MemoryDependencyPredictor.sv`）。
  - 已 commit 但還沒寫進 D$ 的 store，load 也要能 forward（spec 有寫）。
  - 裝置位址的 load/store 不能推測，見 (3)。

### (3) ROB head blocking

- 問題：ROB 依序退休，head 那條沒完成，後面全部完成也不能退休。head 卡住久了，ROB 滿 → dispatch 停 → 整條管線停。
- 會卡住 head 的情況：
  - D$ miss 的 load（最常見）
  - 除法（固定 34 週期，或 D-017 之後的變動延遲）
  - **刻意**卡在 head 的指令：CSR、`mret`、`wfi`、`fence.i`、裝置存取（spec 規定只能在 head 執行），這些是序列化點
- spec 的要求：週期分類裡要分出「head 等 D$ miss」「head 等裝置」「head 在執行（除法或相依鏈）」「序列化或 trap」「ROB 滿」等，所以 head 為什麼卡住要能量出來。
- 減輕方法（多數屬於「贏 RSD」的改進，要先量過再決定）：加大 ROB（視窗實驗）、non-blocking D$ 讓多個 miss 重疊（已在 spec，2 個 MSHR）、除法提早結束（D-017）、序列化指令盡量少。
- 還要定：週期分類的優先順序（spec 要求寫明）。

### (4) 實體暫存器不夠用（PRF 壓力）

- 問題：RSD-matched 有 64 個實體暫存器，其中 32 個永遠被架構狀態佔住，所以同時在飛、會寫暫存器的指令最多 32 條，但 ROB 有 64 格。大多數指令都會寫暫存器，所以 FreeList 常常比 ROB 先用完，rename 就停了。
- 影響：視窗名義上 64，實際可能只有約 32；「加大視窗」的歸因實驗要把 PRF 和 ROB 一起放大（spec 的 window 項目本來就是一起放大）。
- 要做的：週期分類或事件計數器要能分出「FreeList 空」和「ROB 滿」，否則會誤判瓶頸。RSD 也有同樣的限制，所以 RSD-matched 對比是公平的。
- 還要定：FreeList 空時算在哪個分類（spec 的分類裡沒有獨立一項，可能歸 "other"，要寫明）。

### (5) PRF / RAT 的讀寫埠數量

- 問題：RSD-matched 有 5 條執行管線（2 ALU、1 complex、1 load、1 store），每條讀 2 個來源，PRF 約需 10 個讀埠；會寫回的管線約 4 條，要 4 個寫埠。RAT 在 2-wide rename 下要 4 個讀埠（來源）+ 2 個讀埠（舊目的地）+ 2 個寫埠。FPGA 的 BRAM 只有 2 個埠。
- RSD 的做法：`RegisterFile.sv` 用 `DistributedMultiPortRAM`，以 LUT RAM 加 **Live Value Table（LVT）** 組出多讀多寫的 RAM（`Primitives/RAM.sv`）。
- 影響：PRF 的面積和頻率直接進 M9 的 Vivado 比較；寬度越大，埠數越多、成長越快。
- 還要定：Chisel 這邊 PRF 怎麼實作（暫存器陣列 `Reg(Vec)`、LVT 複製 RSD 的作法，或 XOR 型多埠 RAM），要等 M1/M2 量過 elaboration 和 Vivado 結果再決定。

### (6) wakeup + select 的關鍵迴圈

- 問題：一條指令被選中發射後，要在**下一個週期**就讓依賴它的指令可以被選中，相依的指令才能背靠背執行（例如連續的 `add`）。所以「廣播 tag → IQ 每格比對（CAM，D-009）→ 標記 ready → select 選最舊的（D-010）」要在一個週期內完成。這是 OoO 時序最緊的迴圈（Palacharla et al., ISCA 1997）。
- 影響：IQ 越大、廣播來源越多（發射寬度），CAM 比對和最舊優先選擇的電路越深，頻率越低。最舊優先比位置優先更貴。
- 選項（之後量過再定）：維持單週期迴圈（IPC 最好，頻率較低）；或拆成兩週期（頻率高，但相依指令之間多一個空泡）。RSD 有 `WakeupPipelineRegister`，要讀它怎麼處理。
- 還要定：M4 先做單週期版本，M9 前用 Vivado 看這條路徑是不是全晶片最慢的。

### (7) 喚醒與 bypass 的時序（2026-12-08 補，來自學生轉述的外部建議）

- 問題：相依指令要不要背靠背執行（`add x1,..` 下一週期馬上 `add x2,x1,..`）。
  - (a) **背靠背**：producer 被 select 時，就依它的已知延遲（ALU 1 週期、MUL 3 週期）提早廣播 tag；consumer 下一週期被選中，在 RegRead / Execute 由 bypass 網路拿到剛算出的值，不必等寫進 PRF。
  - (b) **等寫回**：Writeback 寫進 PRF 後才廣播，consumer 再去 RegRead。實作簡單，但每個相依都多 2 到 3 週期空泡。
- 注意：若要 (a)，廣播點必須在 **select/issue**，不能在 Writeback（等到 Writeback 才廣播，就一定是 (b)）。load 推測喚醒本來就是「發射時假設 hit、提早廣播」，所以 (a) 和既有決定是一致的。
- RSD：發射時依延遲提早喚醒（`WakeupPipelineRegister`，細節待讀）。
- Claude 建議：(a)，否則 IPC 會明顯輸 RSD。
- **學生決定：(a) 背靠背（D-019，2026-12-08）**。
- Bypass 範圍（D-020）：照 RSD，來源為整數 EX、整數 WB、記憶體 MA、記憶體 WB（`RegisterFile/BypassController.sv`），乘除管線不 bypass，其相依指令等 PRF 寫入後再讀。「全接」（加上乘除結果）保留成參數，有時間再當對照實驗。
  RSD 後端：整數 / 乘除 `IS RR EX WB`；記憶體 `IS RR EX MT MA WB`。

### (8) 年齡順序（誰先誰後）

- 環形佇列（ROB、LQ、SQ）：**index + 折返位元**（D-021）。每條指令從 dispatch 起帶 7 bit 的 ROB 年齡標籤（64 格 → 6 bit index + 1 bit wrap），所有 flush 判斷共用一個比較函式。比較規則：wrap 相同 → index 小者較老；wrap 不同 → index 大者較老。RSD 改用 head/tail 範圍比對（`SelectiveFlushDetector`）。
- LSQ：load 在 dispatch 記下當時的 SQ tail（較老的 store = SQ head 到該位置，供 forwarding）；store 記下 LQ tail（較年輕的 load，供違規檢查）。
- 兩種標籤，各管各的（D-021 的實作細節）：

  | 標籤 | 長度（RSD-matched） | 用途 | 誰帶 |
  |---|---|---|---|
  | LQ / SQ 自己的位置 | 4 + 1 = 5 bit | LSQ 內部先後：forwarding 找較老的 store、違規檢查找較年輕的 load | LQ / SQ 格子、load / store 指令 |
  | ROB 位置 | 6 + 1 = 7 bit | 全域先後：flush 時判斷「是否比猜錯的分支 / 違規的 load 年輕」 | 所有在飛的指令 |

  - 每條指令本來就要帶 6 bit ROB index，才能在完成時回報 ROB（store 完成、load 違規通知也用它）；折返位元只是每條多 1 bit。
  - 需要逐一用 7 bit 比較來決定是否 flush 的，是不照順序排的地方：IQ 格子、執行管線中間的暫存器、除法器、MSHR。
  - LQ / SQ 的 flush 不必逐格比較：每條分支在 dispatch 時記下當時的 LQ / SQ tail（各 5 bit），猜錯時直接把 tail 拉回。
  - 寬度都由參數推導（`log2(entries) + 1`），不寫死。
- IQ：非 FIFO，用 **年齡矩陣**（D-022，16×16 bit）。是否用它做 select 由參數決定（D-023）：RSD-matched 用 RSD 的位置式交錯選擇；最舊優先是改進項目，要和 RSD-matched 比較。

## 7. 建議實作順序（對應 MILESTONES）

1. M1：`CoreConfig` 參數 + 所有模組空殼 + 一個 elaboration 測試
2. M2：前端（fetch、decode、rename、gshare/BTB/RAS、恢復）
3. M3：ROB、commit、精確例外、CSR
4. M4：IQ、執行單元、乘除、load 推測喚醒與 replay
5. M5：LSQ、cache、裝置、`fence.i`
6. M6 之後：和 RSD 對比、TAGE 與其他改進
