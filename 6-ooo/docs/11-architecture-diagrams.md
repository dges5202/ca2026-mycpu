# 11 — 架構圖：現在的核心，和 M7 要加的東西

> 由 Claude Code 依 RTL 與 [`09-module-spec.md`](09-module-spec.md) 畫（2026-12-19）。RTL 的結構改了，就在同一個 commit 更新這裡。
> 兩張圖由 `scripts/draw-arch.py` 從同一份底圖畫出來，改圖就改那個腳本再跑一次。
> 第 1 組是現在的 `CoreConfig.RsdMatched`。第 2 組是 M7 的計畫，圖上的東西都還沒有 RTL；要做哪些候選由學生決定，記在 `decision.md`。

## 1. 現在的核心（`RsdMatched`）

### 1.1 指令和資料怎麼走

![現在的核心](img/arch-current.svg)

說明：

- 寫回 PRF 的線沒有畫。bypass 來源是 int 的 EX、WB 和 mem 的 MA、WB，乘除沒有（[D-020](../decision.md)）。
- 相依指令最快隔幾拍發射：ALU 1、load hit 3、mul 5。
- `mdpWait` 的 load（預測會撞到較舊的 store）先發射，再留在 LoadQueue 等；資料回來才喚醒後面的指令。

### 1.2 出錯時怎麼恢復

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

## 2. M7：在上面加的東西

**綠色實線**是規格要求的歸因項目，一定要量。**黃色虛線**是已經記下來的候選，還沒決定要不要做。

![M7 要加上去的東西](img/arch-m7.svg)

| 標號 | 加什麼 | 狀態 | 已知的數字 |
|---|---|---|---|
| ① | TAGE | 規格要求 | 在 RSD 上試：CoreMark×10 +13.8%，Dhrystone −4.9%（D-048；假設一拍查完） |
| ② | 跨 line 取指 | 規格要求 | 沒有量過 |
| ③ | 加寬（寬度未定） | 規格要求 | 沒有量過 |
| ④ | 加大視窗（大小未定） | 規格要求 | 沒有量過 |
| I-3 | 取指階段的 RAS + 還原 | 候選 | 在 RSD 上試：CoreMark×10 +0.7%，Dhrystone +2.1%（`08-branch-prediction.md`） |
| I-5 | PRF 約 96 | 候選（D-074 註記） | 沒有量過 |
| I-7 | store sets | 候選 | 沒有量過 |
| I-10 | 最舊優先挑選 | 保留給學生手寫（D-023、D-086） | 沒有量過 |
| I-11 | 乘除 bypass | 候選（D-020，有時間才做） | 沒有量過 |
| I-17 | checkpoint 還原 | 候選 | 沒有量過 |
| I-18 | 前端 queue | 候選 | 沒有量過 |
| I-20 | miss 資料回來就重讀 | 候選 | 每次 miss 少 4 拍（延遲測試推算） |

圖上只放會改到這張圖的候選。其他想法（I-1、I-2、I-8、I-9、I-12～I-16、I-19、I-21）在 [`10-ideas.md`](10-ideas.md)。

每一項先單獨加在 `RsdMatched` 上量，再量合在一起的效果。設定只看 CoreMark 選，選定並 commit 之後才跑 Dhrystone 和 Embench（[D-103、D-105](../decision.md)）。
