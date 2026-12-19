# 想法清單（還沒決定要做）

> 這裡只放**可能的作法**，不是決定，也不是待做事項。Cursor 不要主動實作這裡的任何一項。
> 要做哪一項，由學生決定並記進 `decision.md`。時間點：第二階段（M7），也就是跟 RSD 打平之後（D-084）。
> 標「估計」的是依原理判斷，沒有量過。

## 1. 為什麼不直接把管線切很長

- 當代 x86 大約 15 到 20 級（概數，未查證），主要是為了 5 GHz 以上的時脈，以及 x86 不固定長度的解碼。
- 我們的輸贏看 IPC，時脈是另外報告的成本。前端每多一級，猜錯就多賠 1 拍。
- 「喚醒 → 挑選」和 ALU bypass 切成兩拍，相依指令就不能背靠背，IPC 會掉。
- 前端深度在 spec 裡本來就要是參數，所以可以量，但不預設加深。

## 2. 候選清單

| # | 想法 | 可能的好處 | 代價 / 風險 | spec 裡的位置 |
|---|------|-----------|-------------|---------------|
| I-1 | 快慢搭配的分支預測（overriding predictor） | TAGE 不必一拍查完，時序比較合理 | 推翻時賠約 2 拍（估計）；要還原分支歷史 | 歸因：TAGE |
| I-2 | 預測和取指分開（預測器先跑，位址排隊） | 蓋掉 I-1 的延遲和部分停頓；可以提早抓 I$ | 多一個佇列和它的 flush；難度中等 | 不在必做清單 |
| I-3 | 取指階段的 RAS | `ret` 在取指就猜對；RSD 實驗中 slre 約 +11% | 猜錯要還原 RAS | 不在必做清單 |
| I-4 | 加大視窗（ROB / IQ / LSQ / PRF 一起） | 看得更遠，比較不會被長延遲卡住 | IQ 和 PRF 的面積、時脈 | 歸因：window |
| I-5 | 只加大 PRF（約 96，D-074） | rename 比較不會因為沒有空暫存器而停 | PRF 面積；編號變 7 bit | 額外實驗 |
| I-6 | 更寬的取指 / rename / commit | IPC 上限提高 | 埠數變多；8B line 要跨 line 取指 | 歸因：width、跨 line 取指 |
| I-7 | Store sets | 相依預測更準，少誤擋和重來 | 表格和 store 追蹤 | 選做 |
| I-8 | 指令融合（例如 `lui`+`addi`）；另外同運算元的 `div`+`rem` 共用一次除法（學生提出，2026-12-17） | 省 IQ / ROB 的格子；縮短相依鏈（例如查表的 `slli`+`add`+`lw`）；`div`+`rem` 省一整個除法（約 34 拍） | `minstret` 和逐條比對仍要算兩條；兩條要在同一個取指 line 才好合；例外要能拆開；`div`+`rem` 寫兩個 rd | 不在必做清單 |

I-8 的統計（Embench 19 個程式、6491 萬條指令，每千條出現幾次；`comparison/results/fusion-pairs.md`，`scripts/fusion_stats.py`）：`lui+addi` 7.7、`lui`+load/store 5.9、`add`+load 5.9、`slli+add` 5.5、`slli+srli` 5.0、`auipc+addi` 0.3、`auipc+jalr` 0；比較加分支（`slt`+分支）0（編譯器直接用 `blt` / `bge`）；`div`+`rem` 同運算元 0.8，只在 cubic、minver、nbody、st、wikisort（軟體浮點）；ud 的除法每千條 33.8 個但沒有成對。全部加起來約 3%，兩條在同一個 8 byte line 的約 1.3%。
| I-9 | 迴圈預測（D-072） | 固定圈數的長迴圈 | 圈數要還原；先用軟體模型評估 | 不在必做清單 |
| I-10 | 最舊優先的挑選（D-023）**← 保留給學生手寫（D-086）** | 關鍵路徑上的指令先走 | 年齡矩陣（D-022） | 額外實驗 |
| I-11 | 完整 bypass（含乘除，D-020） | 乘除結果早點可用 | bypass 線路變多 | 額外實驗 |
| I-12 | IQ 空格的分配順序（先進先出，或編號最小的空格；D-088） | 影響誰先被選走；也可以試 flush 後不等還格子 | 對齊 RSD 之後才做，當作實驗 | 額外實驗 |
| I-13 | 記憶體指令有自己的 IQ（IQ 分家，像 AMD Zen 的 AGU 排程器、BOOM 的 int / mem IQ）；學生提出，2026-12-16 | 等 load 結果的指令不會塞滿 ALU 那邊的位子；每個 IQ 的挑選邏輯比較小；記憶體 IQ 可以用不同的挑法 | 總格數一樣時，一邊滿另一邊空也得停 rename；要定各 IQ 大小；跟 RSD 不同。等匯流排的延遲不在 IQ 裡，光拆 IQ 不會讓記憶體變快。理想記憶體下量不出差別，要等 cache 會 miss（M5）之後再量，可以跟 I-12 一起比 | 額外實驗 |
| I-14 | load 存取和位址計算拆開：EX 算完位址就把 load 交給 LSQ，LSQ 自己去 cache 拿資料、回寫、喚醒（BOOM 的作法）；跟 I-13 同一次討論 | cache miss 不用 replay；多個 miss 可以同時在外面等（配 MSHR） | LSQ 要記每個 load 的狀態、有自己的回寫埠和 cache 埠仲裁；hit 仍要固定延遲提早喚醒，miss 改成等資料，兩種喚醒混在一起最複雜；跟 RSD 不同。先在 M5 量 replay 的次數和損失再決定 | 額外實驗 |
| I-15 | memory order violation 改成部分重播：只重做撞到的 load 和真的用到它結果的指令，其他不清（學生提出，2026-12-16）。現在是從 load 開始全部清掉重抓（D-015）；RSD 也不是部分重播，它在 store commit 時清掉 store 之後的全部 | 不用重抓、重新 decode 和 rename，省前端十幾拍；跟 load 無關的年輕指令不用重做 | 要追蹤錯的值一路傳給了誰（含已寫回、已被讀走的）；被污染的指令可能改了分支方向或 store 的位址 / 資料，都要能撤回；很難驗證。值不值得看 violation 多常發生：有相依預測器時通常很少，M6 用 `violationCount` 量每千條幾次、每次損失幾拍再決定 | 額外實驗 |
| I-16 | 裝置 load 不清管線：算好位址後留在 LQ，等到它是 ROB head、而且沒有更舊的 store 才讀裝置（學生提出放進清單，2026-12-16，D-092）。現在照 RSD：先標記，到 ROB head 時從 load 清掉重抓，序列化後再讀 | 每個裝置 load 省一次清管線和重抓（十幾到二十幾拍）；讀 UART 狀態、讀 mtime 的迴圈會快很多 | 跟 RSD 不同，要記進 docs/02；要等 M6 量過裝置 load 有多常見再決定 | 額外實驗 |
| I-17 | 分支猜錯用 checkpoint 恢復：每個分支存一份 rename 表的快照，猜錯時一拍還原，不用 ROB walk（學生提出放進清單，2026-12-16）。現在照 RSD 用 ROB walk，窗口塞滿錯誤路徑時猜錯要 40 拍（空的時候 18 拍） | 猜錯的代價跟錯誤路徑長度無關，省掉 walk 的十幾到二十幾拍 | 每個快照一份 rename 表（面積）；同時未解決的分支數受快照數限制，快照用完時要停 rename；跟 RSD 不同 | 額外實驗 |
| I-18 | 前端解耦：取指和 decode 之間放一個 queue，rename 停的時候取指繼續往裡塞，取指停（I$ miss）的時候 queue 繼續餵 rename（學生提出，2026-12-16） | 藏住 I$ miss 和 rename 短暫停頓的泡泡；平均寬度不變，仍是每拍 2 條 | queue 的面積；猜錯分支時整個 queue 要清空，這段幫不上忙；跟 RSD 不同 | 額外實驗 |
| I-19 | 加寬後段：queue 到 rename 開 4 寬、退休開 3～4 寬、多一個 ALU，取指維持 2 寬（學生提出，2026-12-16；先記錄，要不要做之後再說） | 平均 IPC 仍受限於 2 寬取指；只有卡住之後（例如 ROB head 等 D$ miss）追回來比較快 | rename 表要 4 組 port、同拍 4 條要互相查相依、free list 和 ROB 每拍收 4 條；發射寬度不跟著加會在後面堵住；跟 RSD 寬度不同。做之前先量拍數花在哪裡 | 額外實驗 |
| I-20 | D$ miss 的 load 在 MSHR 拿到資料的那一拍就從 LQ 重讀，不等 RSD 重走 IS→RR→EX 的 4 拍（D-093 的 C，學生提出放進清單，2026-12-16）。現在照 D-093 的 B：MSHR 有資料後 4 拍才重讀 | 每次 D$ miss 少 4 拍（延遲測試 `dcmiss` 21 → 17） | 跟 RSD 不同 | 額外實驗 |
| I-21 | memory renaming（speculative memory bypassing）：rename 時預測「這個 load 會讀到前面某個 store 寫的值」，讓 load 的目的暫存器直接對應到 store 的資料暫存器，事後再驗證（學生提出，2026-12-18）。現在是 load 執行時查 SQ 拿資料（D-015） | 被 forward 的 load 不用等位址和查 SQ，後面的指令馬上能用 | 要一張 store/load 配對預測表；一個實體暫存器給兩個邏輯暫存器用，free list 要改成引用計數；猜錯要清管線；跟 RSD 不同 | 額外實驗 |
| I-22 | 預測會撞到較舊 store 的 load，照 RSD 的規則：留在 IQ 等前面的 store 都發射，再發射並當成 hit 提早喚醒（D-106，2026-12-19）。現在是先發射、在 LQ 等，資料回來才喚醒 | 單一擺放量到的週期：crc32 −6.3%、ud −1.1%、Dhrystone 不變 | CoreMark +1.0%（變慢，原因沒查）；IQ 每格多一組 16 bit 的等待向量。修改檔已有：`verif/probe/held-load-wait-in-iq.patch`，和 Spike 逐條相同 | 額外實驗 |

I-21 的統計（`comparison/results/memory-renaming.md`，`scripts/memren_stats.py`；佔全部 load 的百分比，上限、不限表大小）：前 64 條內同一個 store 寫了 load 的全部位元組的 load，CoreMark 7.7%、Dhrystone 7.7%、Embench 12.6%（各程式從 0 到 50%：crc32 50、cubic 45、minver 37，matmult / aes / edn 約 0）；這些 load 的位址和大小都和 store 一樣。只記上一次配對的預測器：猜對 5.2% / 7.6% / 9.0%，猜錯 2.4% / 0.0% / 3.6%（cubic 猜錯 24%）。store 到 load 多半隔 8～31 條，store 的資料多半已在 SQ，現在的 forward 不慢。粗估 CoreMark 每千條：猜對約 9 次、每次最多省 3～4 拍（load 在關鍵路徑上才省得到），猜錯約 4 次、每次清管線約 15 拍，不加信心計數器會變慢。過擬合的顧慮（學生提出）：配置只看 CoreMark 決定，所以三者分開看。

µop cache 先不列：RISC-V 是固定 4 byte，解碼簡單，好處小。

## 3. I-1 的作法草稿

1. 第 1 拍：BTB 給目標，TAGE 的基本表（bimodal）給方向，取指直接走。
2. 第 2～3 拍：帶 tag 的表出結果。一致就不動；不一致就丟掉剛抓的指令，還原分支歷史，改走 TAGE 的方向。
3. 快的預測用 TAGE 自己的基本表，不另外加一張，這樣才好跟 gshare 比「一樣大的儲存」。
4. 只有 BTB 不夠：它知道跳去哪，不知道會不會跳。
5. TAGE v2 在 RSD 上的 CoreMark×10 +13.8%（D-048）假設一拍查完所有表，改成這種作法後會少一些，要重量。
6. Dhrystone 在同一個實驗是 −4.9%。最佳設定三項都要贏，所以要和 I-3 一起量。

## 4. 我（Claude Code）建議的順序

先做 spec 必做的歸因（TAGE、跨 line、width、window），其中 TAGE 用 I-1 的作法；再看週期分類決定 I-2、I-3、I-5。
其餘有時間再說。這是建議，不是決定。
