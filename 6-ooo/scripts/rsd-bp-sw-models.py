#!/usr/bin/env python3
"""Software gshare (RSD-exact) vs TinyTAGE (BPW-8 4 Kbit) on a branch trace.

Trace format (one line per conditional branch that updates RSD BP):
  <pc_hex> <taken_0_or_1>

Usage:
  python3 scripts/rsd-bp-sw-models.py comparison/raw/.../brtrace.txt
"""
from __future__ import annotations

import argparse
import math
import pathlib
import sys


# RSD Gshare: 2048 x 2-bit, 10-bit global history (MicroArchConf).
PHT_N = 2048
PHT_W = int(math.log2(PHT_N))  # 11
GH_W = 10
INSN_ADDR_BIT_WIDTH = 2  # sizeof(insn)=4 → clog2=2


def to_pht_index_global(pc: int, gh: int) -> int:
    """Match Gshare.sv ToPHT_Index_Global(AddrPath addr, gh)."""
    # addr[PHT_W + INSN_ADDR_BIT_WIDTH - 1 : INSN_ADDR_BIT_WIDTH]
    idx = (pc >> INSN_ADDR_BIT_WIDTH) & (PHT_N - 1)
    # idx[PHT_W-1 : PHT_W-GH_W] ^= gh
    hi_shift = PHT_W - GH_W
    hi_mask = ((1 << GH_W) - 1) << hi_shift
    idx = (idx & ~hi_mask) | (((idx >> hi_shift) ^ (gh & ((1 << GH_W) - 1))) << hi_shift)
    return idx & (PHT_N - 1)


class Gshare:
    """RSD gshare: predict MSB of 2-bit; update from previous value ±1 (not RMW)."""

    def __init__(self) -> None:
        self.pht = [2] * PHT_N  # weakly taken like RSD reset mid+1? RSD uses MAX/2+1 = 2
        self.gh = 0
        self.correct = 0
        self.total = 0

    def predict_update(self, pc: int, taken: int) -> None:
        idx = to_pht_index_global(pc, self.gh)
        prev = self.pht[idx]
        pred = 1 if (prev & 2) else 0
        self.total += 1
        if pred == taken:
            self.correct += 1
        # Update from prev (fetch-time snapshot style), not live RMW
        if taken:
            self.pht[idx] = prev if prev == 3 else prev + 1
        else:
            self.pht[idx] = prev if prev == 0 else prev - 1
        self.gh = ((self.gh << 1) | (taken & 1)) & ((1 << GH_W) - 1)

    @property
    def mpki(self) -> float:
        if self.total == 0:
            return 0.0
        return (self.total - self.correct) * 1000.0 / self.total


# TinyTAGE BPW-8 budget (from patch header)
BASE_N, T1_N, T2_N, T3_N = 512, 128, 64, 64
TAG_W = 8
H1, H2, H3 = 5, 15, 44
# Need long history register for T3 (44 bits); keep 64-bit rolling history
HIST_W = 64


def fold_hist(gh: int, hist_len: int, out_w: int) -> int:
    """Match Tage.sv FoldHist."""
    acc = 0
    pos = 0
    while pos < hist_len:
        chunk = 0
        for b in range(out_w):
            if pos + b < hist_len and ((gh >> (pos + b)) & 1):
                chunk |= 1 << b
        acc ^= chunk
        pos += out_w
    return acc & ((1 << out_w) - 1)


def sat_inc(v: int, bits: int) -> int:
    m = (1 << bits) - 1
    return v if v == m else v + 1


def sat_dec(v: int, bits: int) -> int:
    return v if v == 0 else v - 1


class TinyTAGE:
    """BPW-8 TinyTAGE: base 512×2 + 3 tagged tables (3b ctr + 8b tag + 1b u)."""

    def __init__(self) -> None:
        self.base = [2] * BASE_N
        self.t1_ctr = [4] * T1_N  # weakly taken mid of 3-bit (0..7) → 4
        self.t1_tag = [0] * T1_N
        self.t1_u = [0] * T1_N
        self.t2_ctr = [4] * T2_N
        self.t2_tag = [0] * T2_N
        self.t2_u = [0] * T2_N
        self.t3_ctr = [4] * T3_N
        self.t3_tag = [0] * T3_N
        self.t3_u = [0] * T3_N
        self.gh = 0
        self.correct = 0
        self.total = 0

    def _base_idx(self, pc: int) -> int:
        return (pc >> INSN_ADDR_BIT_WIDTH) & (BASE_N - 1)

    def _t_idx(self, pc: int, n: int, hlen: int) -> int:
        w = int(math.log2(n))
        return ((pc >> INSN_ADDR_BIT_WIDTH) ^ fold_hist(self.gh, hlen, w)) & (n - 1)

    def _t_tag(self, pc: int, n: int, hlen: int) -> int:
        w = int(math.log2(n))
        return (((pc >> (INSN_ADDR_BIT_WIDTH + w)) & ((1 << TAG_W) - 1))
                ^ fold_hist(self.gh, hlen, TAG_W)) & ((1 << TAG_W) - 1)

    def predict_update(self, pc: int, taken: int) -> None:
        # Lookup
        b_i = self._base_idx(pc)
        base_pred = 1 if (self.base[b_i] & 2) else 0

        hits = []  # (provider_id, idx, pred)
        for pid, n, hlen, ctr, tag, u in (
            (1, T1_N, H1, self.t1_ctr, self.t1_tag, self.t1_u),
            (2, T2_N, H2, self.t2_ctr, self.t2_tag, self.t2_u),
            (3, T3_N, H3, self.t3_ctr, self.t3_tag, self.t3_u),
        ):
            i = self._t_idx(pc, n, hlen)
            if tag[i] == self._t_tag(pc, n, hlen):
                hits.append((pid, i, 1 if (ctr[i] >= 4) else 0, ctr, u))

        if hits:
            provider = hits[-1]  # longest
            alt = hits[-2][2] if len(hits) >= 2 else base_pred
            pred = provider[2]
            prov_id, prov_i, _, prov_ctr, prov_u = provider
        else:
            pred = base_pred
            alt = base_pred
            prov_id, prov_i = 0, b_i
            prov_ctr, prov_u = self.base, None

        self.total += 1
        if pred == taken:
            self.correct += 1

        # Update provider counter
        if prov_id == 0:
            prev = self.base[b_i]
            self.base[b_i] = sat_inc(prev, 2) if taken else sat_dec(prev, 2)
        else:
            prev = prov_ctr[prov_i]
            prov_ctr[prov_i] = sat_inc(prev, 3) if taken else sat_dec(prev, 3)
            # useful bit
            if pred != alt:
                if pred == taken:
                    prov_u[prov_i] = 1
                else:
                    prov_u[prov_i] = 0

        # Allocate on mispredict (simple: try longest unused)
        if pred != taken:
            allocated = False
            for n, hlen, ctr, tag, u in (
                (T1_N, H1, self.t1_ctr, self.t1_tag, self.t1_u),
                (T2_N, H2, self.t2_ctr, self.t2_tag, self.t2_u),
                (T3_N, H3, self.t3_ctr, self.t3_tag, self.t3_u),
            ):
                # only allocate above provider
                if n == T1_N and prov_id >= 1:
                    continue
                if n == T2_N and prov_id >= 2:
                    continue
                if n == T3_N and prov_id >= 3:
                    continue
                i = self._t_idx(pc, n, hlen)
                if u[i] == 0:
                    tag[i] = self._t_tag(pc, n, hlen)
                    ctr[i] = 4 if taken else 3
                    u[i] = 0
                    allocated = True
                    break
            if not allocated:
                # decay useful bits on all hit candidates' next tables
                for n, hlen, ctr, tag, u in (
                    (T1_N, H1, self.t1_ctr, self.t1_tag, self.t1_u),
                    (T2_N, H2, self.t2_ctr, self.t2_tag, self.t2_u),
                    (T3_N, H3, self.t3_ctr, self.t3_tag, self.t3_u),
                ):
                    i = self._t_idx(pc, n, hlen)
                    u[i] = 0

        self.gh = ((self.gh << 1) | (taken & 1)) & ((1 << HIST_W) - 1)

    @property
    def mpki(self) -> float:
        if self.total == 0:
            return 0.0
        return (self.total - self.correct) * 1000.0 / self.total


def load_trace(path: pathlib.Path):
    for line in path.read_text().splitlines():
        line = line.strip()
        if not line:
            continue
        pc_s, taken_s = line.split()
        yield int(pc_s, 16), int(taken_s)


def run(path: pathlib.Path) -> dict:
    g, t = Gshare(), TinyTAGE()
    n = 0
    for pc, taken in load_trace(path):
        g.predict_update(pc, taken)
        t.predict_update(pc, taken)
        n += 1
    return {
        "n": n,
        "gshare_mpki": g.mpki,
        "gshare_acc": g.correct / g.total if g.total else 0,
        "tage_mpki": t.mpki,
        "tage_acc": t.correct / t.total if t.total else 0,
    }


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("trace", type=pathlib.Path)
    args = ap.parse_args()
    r = run(args.trace)
    print(f"branches={r['n']}")
    print(f"gshare MPKI={r['gshare_mpki']:.3f}  acc={r['gshare_acc']*100:.3f}%")
    print(f"tage   MPKI={r['tage_mpki']:.3f}  acc={r['tage_acc']*100:.3f}%")
    delta = r["tage_mpki"] - r["gshare_mpki"]
    print(f"tage-gshare MPKI Δ={delta:+.3f}")
    if r["tage_mpki"] < r["gshare_mpki"]:
        print("VERDICT: software TAGE beats gshare → RTL TinyTAGE likely buggy")
    else:
        print("VERDICT: software TAGE also loses/ties → budget/design limit more likely")
    return 0


if __name__ == "__main__":
    sys.exit(main())
