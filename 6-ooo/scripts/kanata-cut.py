#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
"""Cut a sample out of a Kanata 0004 trace: the instructions fetched in the CYCLES cycles from the one in which the first
committed instruction at PC is fetched. Works for traces of this core (scripts/kanata.py) and of RSD.

  scripts/kanata-cut.py trace.kanata sample.kanata PC [CYCLES, default 400]

The same source line has another PC on each core, so give each trace its own (from its objdump).
"""
import sys


def lines(path):
    now = 0
    with open(path, encoding="latin-1") as f:
        next(f)
        for s in f:
            p = s.rstrip("\n").split("\t", 3)
            if p[0] == "C=":
                now = int(p[1])
            elif p[0] == "C":
                now += int(p[1])
            elif len(p) > 1:
                yield now, p


def main():
    src, dst, pc = sys.argv[1], sys.argv[2], int(sys.argv[3], 16)
    length = int(sys.argv[4]) if len(sys.argv) > 4 else 400
    born, at_pc, start = {}, set(), None
    for now, p in lines(src):
        if p[0] == "I":
            born[p[1]] = now
        elif p[0] == "L" and p[2] == "0" and p[3].startswith(f"{pc:08x}:"):
            at_pc.add(p[1])
        elif p[0] == "R":
            if p[1] in at_pc and p[3] == "0":
                start = born[p[1]]
                break
            born.pop(p[1], None)
    if start is None:
        sys.exit(f"no committed instruction at {pc:08x}")
    new, live, last, done = {}, set(), None, 0
    with open(dst, "w", encoding="latin-1") as out:
        out.write("Kanata\t0004\n")
        for now, p in lines(src):
            if p[0] == "I" and start <= now < start + length:
                new[p[1]] = len(new)
                live.add(p[1])
                p[2] = str(new[p[1]])
            elif now >= start + length and not live:
                break
            if p[1] not in new:
                continue
            if p[0] == "R":
                live.discard(p[1])
                done += p[3] == "0"
                p[2] = str(done)  # counted from the cut: Konata takes the last one as the number of commits
            if now != last:
                out.write(f"C=\t{now}\n" if last is None else f"C\t{now - last}\n")
                last = now
            out.write("\t".join([p[0], str(new[p[1]]), *p[2:]]) + "\n")
    print(f"{dst}: cycles {start} to {start + length}, {len(new)} instructions, {done} committed")


if __name__ == "__main__":
    main()
