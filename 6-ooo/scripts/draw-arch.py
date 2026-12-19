#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
"""Draw docs/img/arch-current.svg (CoreConfig.RsdMatched) and docs/img/arch-m7.svg (the same, plus the M7 items).

Both come from the one drawing below, so a change of the core is made once. Run it after editing; no arguments.
"""
import os
from html import escape

OUT = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "docs", "img")
FONT = "'Microsoft JhengHei','PingFang TC','Noto Sans CJK TC','Noto Sans TC',sans-serif"
W, H = 1480, 1010


class Svg:
    def __init__(self, h):
        self.o = [
            f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {W} {h}" width="{W}" height="{h}" font-family="{FONT}">',
            '<defs><marker id="a" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="7" markerHeight="7" '
            'orient="auto-start-reverse"><path d="M0 0L10 5L0 10z" fill="#455a64"/></marker></defs>',
            f'<rect width="{W}" height="{h}" fill="#ffffff"/>',
        ]

    def text(self, x, y, s, size=14, color="#1c262b", weight=400, anchor="middle"):
        self.o.append(f'<text x="{x}" y="{y}" font-size="{size}" fill="{color}" font-weight="{weight}" '
                      f'text-anchor="{anchor}">{escape(s)}</text>')

    def panel(self, x, y, w, h, title):
        self.o.append(f'<rect x="{x}" y="{y}" width="{w}" height="{h}" rx="10" fill="#f6f8f9" stroke="#cfd8dc"/>')
        self.text(x + 14, y + 22, title, 14, "#546e7a", 700, "start")

    def box(self, x, y, w, h, title, lines=(), fill="#e3eaee"):
        self.o.append(f'<rect x="{x}" y="{y}" width="{w}" height="{h}" rx="6" fill="{fill}" stroke="#78909c" stroke-width="1.3"/>')
        n = 1 + len(lines)
        y0 = y + h / 2 - (n - 1) * 9.5 + 5
        self.text(x + w / 2, y0, title, 15, weight=700)
        for i, l in enumerate(lines, 1):
            self.text(x + w / 2, y0 + 19 * i, l, 13, "#37474f")

    def line(self, pts, label=None, at=None, both=False, dash=False, anchor="middle"):
        d = "M" + "L".join(f"{x} {y}" for x, y in pts)
        self.o.append(f'<path d="{d}" fill="none" stroke="#455a64" stroke-width="1.5" marker-end="url(#a)"'
                      + (' marker-start="url(#a)"' if both else "") + (' stroke-dasharray="5 4"' if dash else "") + "/>")
        if label:
            self.text(at[0], at[1], label, 12.5, "#37474f", anchor=anchor)

    def chip(self, x, y, w, s, must):
        st = ('fill="#c8e6c9" stroke="#2e7d32" stroke-width="2"' if must
              else 'fill="#fff3c4" stroke="#b7791f" stroke-width="1.4" stroke-dasharray="5 3"')
        self.o.append(f'<rect x="{x}" y="{y}" width="{w}" height="24" rx="12" {st}/>')
        self.text(x + w / 2, y + 17, s, 13, weight=700 if must else 400)

    def save(self, name):
        os.makedirs(OUT, exist_ok=True)
        with open(os.path.join(OUT, name), "w", encoding="utf-8", newline="\n") as f:
            f.write("\n".join(self.o + ["</svg>"]) + "\n")


def core(s, title, sub):
    s.text(60, 36, title, 20, weight=700, anchor="start")
    s.text(60, 60, sub, 14, "#546e7a", anchor="start")

    # front end
    s.panel(40, 165, 1150, 135, "前端：依序，每拍 2 條")
    fe = [("NP", ["算下一個 PC", "送出 I$ 讀取"]), ("IF", ["gshare 2048", "BTB 1024"]), ("PD", ["解碼"]),
          ("ID", ["RAS 4", "修正跳躍目標"]), ("RN", ["RenameMap, FreeList", "配置 ROB / LQ / SQ"]), ("DS", ["寫進 IQ"])]
    for i, (t, l) in enumerate(fe):
        s.box(60 + 190 * i, 200, 155, 80, t, l)
        if i:
            s.line([(25 + 190 * i, 240), (60 + 190 * i, 240)])
    s.box(1270, 200, 160, 80, "ROB 64", ["依程式順序", "猜錯時往回 walk 還原"])
    s.line([(930, 200), (930, 140), (1350, 140), (1350, 200)], "配置", (1230, 133))
    s.box(1270, 350, 160, 100, "CM", ["依序退休，每拍 2 條", "CommitMap, CSR", "放行 SQ 的 store"])
    s.line([(1350, 280), (1350, 350)])

    # back end
    s.panel(250, 345, 940, 345, "後端：亂序，每拍最多發射 5 條")
    s.line([(1087, 280), (1087, 322), (475, 322), (475, 385)])
    s.box(280, 385, 210, 80, "SC：IssueQueue 16", ["喚醒，RSD 式挑選"])
    s.box(280, 565, 210, 80, "ReplayQueue 20", ["拿到無效資料的指令", "再發射時優先於 IQ"])
    s.box(575, 385, 190, 80, "IS → RR", ["讀 PRF 64", "bypass：int、load"])
    s.line([(490, 425), (575, 425)])
    s.line([(490, 605), (545, 605), (545, 445), (575, 445)])
    lanes = [("int ×2", "EX → WB"), ("complex ×1", "mul 3 拍，div 提早結束"), ("load ×1", "EX → MT → MA → WB，CSR"),
             ("store ×1", "EX → MT → WB")]
    for i, (t, l) in enumerate(lanes):
        y = 375 + 77 * i
        s.box(850, y, 230, 48, t, [l])
        s.line([(765, 425), (808, 425), (808, y + 24), (850, y + 24)])
        s.o.append(f'<path d="M1080 {y + 14}H1225" stroke="#455a64" stroke-width="1.5" fill="none"/>')
    s.line([(1225, 620), (1225, 240), (1270, 240)], "完成", (1247, 232))

    # memory
    s.panel(250, 715, 940, 205, "記憶體")
    s.box(60, 385, 150, 80, "I$ 4 KiB", ["2-way，line 8 B"])
    s.line([(135, 385), (135, 322), (327, 322), (327, 280)])
    s.box(60, 755, 150, 80, "主記憶體", ["64 bit，固定延遲"])
    s.line([(135, 755), (135, 465)])
    s.box(470, 755, 200, 80, "D$ 4 KiB", ["2-way，write-back", "2 個 MSHR"])
    s.line([(210, 795), (470, 795)], "miss / 寫回", (360, 787), both=True)
    s.box(780, 755, 150, 80, "SQ 16", ["還沒寫入的 store"])
    s.line([(780, 795), (670, 795)], "退休後寫入", (725, 787))
    s.line([(885, 654), (885, 755)], "位址 + 資料", (878, 705), anchor="end")
    s.box(1025, 755, 150, 80, "LQ 16", ["load 留到退休"])
    s.line([(930, 795), (1025, 795)], "forward", (977, 787))
    s.line([(1080, 563), (1120, 563), (1120, 755)], "位址", (1127, 705), anchor="start")
    s.line([(570, 835), (570, 896), (1100, 896), (1100, 835)], "load 讀到的資料", (725, 889))
    s.box(1270, 530, 160, 80, "相依預測表 1024", ["RN 讀：load 要不要等"])
    s.line([(1175, 780), (1350, 780), (1350, 610)], "順序違規", (1262, 772))
    s.box(1270, 825, 160, 80, "裝置", ["UART, CLINT, SimCtrl", "只在 ROB 最前面存取"])
    s.line([(1175, 815), (1225, 815), (1225, 865), (1270, 865)], dash=True, both=True)


def current():
    s = Svg(945)
    core(s, "圖 1：現在的核心（RsdMatched）", "大小和 RSD v1.2.0 對齊。每一格是一個管線階段或佇列。CSR、mret、wfi、fence.i 只在 ROB 最前面執行。結果寫回 PRF 的線沒有畫。")
    s.save("arch-current.svg")


def m7():
    s = Svg(1075)
    core(s, "圖 2：M7 要加上去的東西", "底圖和圖 1 一樣。標籤貼在會被改到的地方。")
    must = [(156, 92, 114, "① TAGE 4 Kbit"), (278, 92, 130, "② 跨 line 取指"), (893, 92, 90, "③ 加寬"), (1270, 458, 90, "③ 加寬"),
            (1270, 287, 72, "④ 加大"), (280, 472, 80, "④ 加大"), (575, 472, 80, "④ 加大"), (780, 842, 80, "④ 加大"),
            (1112, 842, 70, "④ 加大")]
    cand = [(170, 124, 238, "I-3  RAS 移到取指（加還原）"), (735, 124, 150, "I-18  前端 queue"), (735, 92, 150, "I-17  checkpoint"),
            (368, 472, 160, "I-10  最舊優先"), (280, 503, 248, "I-22  等 store 發射就放行 load"), (575, 503, 150, "I-5  PRF 約 96"), (850, 502, 200, "I-11  乘除也能 bypass"),
            (285, 842, 270, "I-20  miss 資料一回來就重讀"), (1270, 499, 160, "I-7  store sets")]
    for x, y, w, t in must:
        s.chip(x, y, w, t, True)
    for x, y, w, t in cand:
        s.chip(x, y, w, t, False)
    s.chip(60, 955, 110, "綠色實線", True)
    s.text(182, 972, "規格要求的四項，一定要量：① TAGE（和 gshare 一樣大）  ② 跨 line 取指  ③ 加寬（取指、rename、退休）  ④ 加大視窗（ROB、IQ、LQ、SQ、PRF）", 14, anchor="start")
    s.chip(60, 990, 110, "黃色虛線", False)
    s.text(182, 1007, "候選：已經記在 docs/10-ideas.md，還沒決定要不要做。I-10 最舊優先保留給學生手寫（D-086）", 14, anchor="start")
    s.text(60, 1043, "③、④ 的大小都還沒決定。①、② 已做好，用設定切換；其他標籤都還沒放進核心。", 14, "#546e7a", anchor="start")
    s.save("arch-m7.svg")


if __name__ == "__main__":
    current()
    m7()
