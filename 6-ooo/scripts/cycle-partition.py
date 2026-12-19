#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
"""Cycle accounting from `bench-sim <elf> +states=<file>`.

Table 1: the spec's partition. A cycle without a commit counts in exactly one category: the first, in the priority given,
whose condition holds. --priority window (structure full first) or head (reason at the ROB head first, the spec's list order).
Table 2: rename slots (renameWidth per cycle): used, or lost and why. Both are priority-based, not causal.
Usage: cycle-partition.py [--priority window|head] [--width 2] label[@rename width]=file ...
"""
import argparse
import collections

# Fields of ooo.csr.CycleState, top bit first, with their widths.
FIELDS = [("renamed", 3), ("headKind", 2)] + [(n, 1) for n in (
    "headValid headBusy headMiss headDev serial trap robFull iqFull lqFull sqFull noReg iqReturn walk rnHas refill "
    "icMiss intLeft intIdle loadLeft retireMore").split()]

FRONT = [("front end empty: after a flush", lambda s: not s.headValid and s.refill),
         ("front end empty: I$ miss", lambda s: not s.headValid and s.icMiss),
         ("front end empty: other", lambda s: not s.headValid)]
HEAD = [("head waits on a D$ miss", lambda s: s.headMiss),
        ("head waits on a device", lambda s: s.headDev),
        ("head executes: divide", lambda s: s.headBusy and s.headKind == 2),
        ("head executes: load, D$ hit", lambda s: s.headBusy and s.headKind == 1),
        ("head executes: other", lambda s: s.headBusy)]
SERIAL = [("serialization or trap", lambda s: s.serial or s.trap)]
FULL = [("reorder buffer full", lambda s: s.robFull),
        ("issue queue full", lambda s: s.iqFull),
        ("load or store queue full", lambda s: s.lqFull or s.sqFull)]
OTHER = [("other", lambda s: True)]
ORDER = {"window": SERIAL + FRONT + FULL + HEAD + OTHER, "head": SERIAL + FRONT + HEAD + FULL + OTHER}

SLOTS = [("serialization or trap", lambda s: s.serial or s.trap),
         ("mispredict etc.: RN has a group, undo not done", lambda s: s.rnHas and s.refill and (s.walk or s.iqReturn)),
         ("mispredict etc.: front end refills", lambda s: s.refill),
         ("flushed IQ entries return", lambda s: s.rnHas and s.iqReturn),
         ("reorder buffer full", lambda s: s.rnHas and s.robFull),
         ("no free physical register", lambda s: s.rnHas and s.noReg),
         ("issue queue full", lambda s: s.rnHas and s.iqFull),
         ("load or store queue full", lambda s: s.rnHas and (s.lqFull or s.sqFull)),
         ("front end: I$ miss", lambda s: not s.rnHas and s.icMiss),
         ("front end: other bubble", lambda s: not s.rnHas),
         ("other", lambda s: True)]


def decode(word):
    s, at = {}, sum(w for _, w in FIELDS)
    for name, w in FIELDS:
        at -= w
        s[name] = word >> at & ((1 << w) - 1)
    return argparse.Namespace(**s)


def first(rules, s):
    return next(name for name, cond in rules if cond(s))


ap = argparse.ArgumentParser()
ap.add_argument("--priority", choices=ORDER, default="window")
ap.add_argument("runs", nargs="+")
a = ap.parse_args()
part, slots, anyFull, total = [], [], [], []
names = [r.split("=", 1)[0].split("@")[0] for r in a.runs]
widths = [int((r.split("=", 1)[0].split("@") + ["2"])[1]) for r in a.runs]
for run, width in zip(a.runs, widths):
    p, q, f, n = collections.Counter(), collections.Counter(), collections.Counter(), 0
    for line in open(run.split("=", 1)[1]):
        commits, word, cycles = line.split()
        commits, s, cycles = int(commits), decode(int(word, 16)), int(cycles)
        n += cycles
        p[f"commits {commits}" if commits else first(ORDER[a.priority], s)] += cycles
        q["used"] += s.renamed * cycles
        lost = (width - s.renamed) * cycles
        q["group not full" if s.renamed else first(SLOTS, s)] += lost
        f["int ready, not selected: all lanes used"] += cycles * (s.intLeft and not s.intIdle)
        f["int ready, not selected: a lane idle"] += cycles * (s.intLeft and s.intIdle)
        f["load ready, not selected"] += cycles * s.loadLeft
        f["all commit slots used, one more could commit"] += cycles * s.retireMore
        f["issue queue full and nothing ready is left over"] += cycles * (s.iqFull and not s.intLeft and not s.loadLeft)
        for k in ("robFull", "iqFull", "lqFull", "sqFull", "noReg"):
            f[k] += cycles * getattr(s, k)
    committing = sum(v for k, v in p.items() if k.startswith("commits"))
    assert n - committing == sum(v for k, v in p.items() if not k.startswith("commits"))
    assert sum(q.values()) == width * n
    part.append(p); slots.append(q); anyFull.append(f); total.append(n)


def table(title, rows, data, scales):
    print(f"\n| {title} | " + " | ".join(names) + " |\n|---|" + "---:|" * len(names))
    for r in rows:
        if any(d[r] for d in data):
            print(f"| {r} | " + " | ".join(f"{d[r]} ({100 * d[r] / (t * w):.1f} %)" for d, t, w in zip(data, total, scales)) + " |")


ones = [1] * len(total)
print("cycles: " + ", ".join(f"{n} {t}" for n, t in zip(names, total)))
table(f"Cycles, priority `{a.priority}`", [f"commits {n}" for n in (4, 3, 2, 1)] + [n for n, _ in ORDER[a.priority]], part, ones)
table("Rename slots", ["used", "group not full"] + [n for n, _ in SLOTS], slots, widths)
table("Cycles in which it holds, whatever else does", ["robFull", "iqFull", "lqFull", "sqFull", "noReg",
      "issue queue full and nothing ready is left over", "int ready, not selected: all lanes used",
      "int ready, not selected: a lane idle", "load ready, not selected", "all commit slots used, one more could commit"], anyFull, ones)
