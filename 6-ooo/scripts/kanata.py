#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
"""Kanata 0004 pipeline trace (for Konata v1.2.0) from the log of a core built with `pipeLog`.

  PIPE_LOG=1 scripts/build-bench-sim.sh ... ; bench-sim prog.elf 2> pipe.log
  scripts/kanata.py pipe.log trace.kanata [--cycles FROM:TO] [--dump objdump -d output]

Stages: F (IF; next-PC and the I$ access before it are not shown), Pd, D, Rn, Ds, Sc (waits in the issue queue), Is, Rr, X
(EX; a mul or div stays in X), Mt (a load that waits for data stays in Mt), Ma, Wb, Cw (complete, waits for commit), Cm;
Rp: waits in the replay queue, from which it goes to Is again. Prints how many instructions committed and were flushed.
"""
import argparse
import collections
import re
import sys


class Trace:
    def __init__(self, lo, hi, text):
        self.lo, self.hi, self.text = lo, hi, text
        self.out = collections.defaultdict(list)  # cycle -> lines
        self.pc, self.stage, self.first = {}, {}, {}  # of the live instructions, by id
        self.next = self.retired = self.flushed = 0
        self.last_commit = -1
        self.tag = {}  # ROB tag -> id
        self.front = None  # [stage][slot] -> id or None, IF first
        self.held = False  # IF keeps its group from the cycle before
        self.in_ds = []
        self.commits = []  # pcs, in order

    def emit(self, t, *f):
        if self.lo <= t <= self.hi:
            self.out[t].append("\t".join(map(str, f)))

    def new(self, t, pc, inst):
        i = self.next
        self.next += 1
        self.pc[i], self.first[i] = pc, t
        if self.lo <= t <= self.hi:
            self.emit(t, "I", i, i, 0)
            self.emit(t, "L", i, 0, f"{pc:08x}: {self.text.get(pc, f'{inst:08x}')}")
        return i

    def shown(self, i):
        return self.lo <= self.first[i] <= self.hi

    def enter(self, t, i, stage):
        if i in self.pc and self.stage.get(i) != stage:
            self.stage[i] = stage
            if self.shown(i):
                self.emit(t, "S", i, 0, stage)

    def end(self, t, i, flushed):
        if i not in self.pc:
            return
        if self.shown(i):
            self.emit(t, "R", i, self.flushed if flushed else self.retired, int(flushed))
        self.flushed += flushed
        self.retired += not flushed
        del self.pc[i], self.first[i]
        self.stage.pop(i, None)

    def names(self, n):
        return ["F"] + [f"P{k}" for k in range(1, n - 4)] + ["Pd", "D", "Rn"]

    def cycle(self, t, ev):
        _, stall, clear, rn, stages = ev["FE"][0]
        n = stages - 1  # IF to RN
        width = max([len(g) for g in self.front or [[]]] + [s + 1 for _, s, _, _ in ev["IF"]] + [1])
        if self.front is None:
            self.front = [[] for _ in range(n)]
        names = self.names(stages)
        fe = self.front
        if not self.held:
            fe[0] = []
        fe[0] += [None] * (width - len(fe[0]))
        for _, slot, pc, inst in ev["IF"]:
            if fe[0][slot] is None:
                fe[0][slot] = self.new(t, pc, inst)
                self.enter(t, fe[0][slot], "F")
        for slot, i in enumerate(fe[-1]):  # decode removed it: after a jump that it found
            if i is not None and not rn >> slot & 1:
                self.end(t, i, True)
                fe[-1][slot] = None
        for i in self.in_ds:
            self.enter(t, i, "Sc")
        self.in_ds = []
        for _, slot, tag in ev["EN"]:
            self.tag[tag] = fe[-1][slot]
            fe[-1][slot] = None
        # a replayed instruction is in Rp from the cycle it is recorded; the order below is that of the pipeline
        for s in ("Ds", "Is", "Rr", "X", "Rp", "Mt", "Ma", "Wb"):
            for _, tag in ev[s]:
                i = self.tag.get(tag)
                self.enter(t, i, s)
                if s == "Ds":
                    self.in_ds.append(i)
                if s == "Wb":
                    self.enter(t + 1, i, "Cw")
        for _, tag in ev["Cm"]:
            i = self.tag[tag]
            if i not in self.pc or i <= self.last_commit:
                sys.exit(f"cycle {t}: tag {tag} commits, but instruction {i} is not live or not in order")
            self.last_commit = i
            self.commits.append(self.pc[i])
            self.enter(t, i, "Cm")
            self.end(t + 1, i, False)
        for _, tag, drop in ev["FL"]:
            keep = self.tag.get(tag, -1) - drop
            waiting = {i for g in fe for i in g if i is not None}
            for i in [i for i in self.pc if i > keep and i not in waiting]:
                self.end(t + 1, i, True)
        if clear:
            for g in fe:
                for i in g:
                    if i is not None:
                        self.end(t + 1, i, True)
            self.front = [[] for _ in range(n)]
        elif not stall:
            self.front = [[]] + fe[:-1]
            for name, g in zip(names, self.front):
                for i in g:
                    if i is not None:
                        self.enter(t + 1, i, name)
        self.held = bool(stall and not clear)


def main():
    a = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    a.add_argument("log")
    a.add_argument("out")
    a.add_argument("--cycles", default="0:1000000000", help="instructions fetched in these cycles")
    a.add_argument("--dump", help="output of objdump -d, for the text of the instructions")
    a.add_argument("--pcs", help="write the pc of every committed instruction to this file")
    a = a.parse_args()
    lo, hi = map(int, a.cycles.split(":"))
    text = {}
    if a.dump:
        for line in open(a.dump):
            m = re.match(r"\s*([0-9a-f]+):\s+[0-9a-f]+\s+(.*)", line)
            if m:
                text[int(m[1], 16)] = " ".join(m[2].split())
    tr = Trace(lo, hi, text)
    now, ev = None, collections.defaultdict(list)
    for line in open(a.log):
        f = line.split()
        if len(f) < 4 or f[0] != "PL":
            continue
        t = int(f[1])
        if t != now:
            if "FE" in ev:
                tr.cycle(now, ev)
            now, ev = t, collections.defaultdict(list)
        base = [int(x) for x in f[3:4]] + [int(x, 16) for x in f[4:]] if f[2] == "IF" else [int(x) for x in f[3:]]
        ev[f[2]].append((t, *base))
    if "FE" in ev:
        tr.cycle(now, ev)
    with open(a.out, "w") as out:
        out.write("Kanata\t0004\n")
        last = None
        for t in sorted(tr.out):
            out.write(f"C=\t{t}\n" if last is None else f"C\t{t - last}\n")
            last = t
            out.write("\n".join(tr.out[t]) + "\n")
    if a.pcs:
        with open(a.pcs, "w") as out:
            out.writelines(f"{p:08x}\n" for p in tr.commits)
    print(f"{tr.retired} committed, {tr.flushed} flushed, {len(tr.pc)} in flight at the end")


if __name__ == "__main__":
    main()
