#!/usr/bin/env python3
"""Replay the commits of the standalone term-project repository into the Lab fork under 6-ooo/ (D-126, ADR-0010).

Each replayed commit has the fork's tree at the start commit plus the original commit's tree at 6-ooo/, the original
author, e-mail and date, the importer as committer at the time of the import, a subject rewritten to the fork's commit
rules (subjects.tsv), a body that names the original commit and quotes its whole message, the original Co-authored-by
trailers unchanged, and the Change-Id that continues the fork's hash chain (tools/hashchain.c: next(previous link, tree)).

  replay-standalone.py SRC DST START SUBJECTS     prints the new tip; refs are not changed
"""
import os
import subprocess
import sys
import tempfile
import textwrap


def git(repo, *args, input=None, env=None):
    return subprocess.run(["git", "-C", repo, *args], input=input, env=env, check=True,
                          capture_output=True, text=True).stdout


def main():
    src, dst, start, subjects_path = sys.argv[1:5]
    subjects = {}
    for line in open(subjects_path):
        if line.strip():
            short, subject = line.rstrip("\n").split("\t")
            subjects[short] = subject

    commits = git(src, "rev-list", "--reverse", "HEAD").split()
    if len(commits) != len(subjects):
        sys.exit(f"{len(commits)} commits but {len(subjects)} subjects")

    hc = os.path.join(tempfile.mkdtemp(), "hashchain")
    subprocess.run(["cc", "-O2", "-o", hc, os.path.join(dst, "tools/hashchain.c")], check=True)

    git(dst, "fetch", "-q", "--no-tags", src, "HEAD:refs/replay/standalone")
    base_entries = git(dst, "ls-tree", start + "^{tree}")
    if "\t6-ooo\n" in base_entries:
        sys.exit("the start commit already has 6-ooo/")

    parent = git(dst, "rev-parse", start).strip()
    prev = git(dst, "log", "-1", "--format=%(trailers:key=Change-Id,valueonly)", parent).strip()
    if not prev.startswith("I") or len(prev) != 41:
        sys.exit(f"start commit has no valid Change-Id: {prev!r}")
    prev = prev[1:]

    for sha in commits:
        short = sha[:7]
        subject = subjects.get(short)
        if subject is None:
            sys.exit(f"no subject for {short}")
        sub_tree = git(dst, "rev-parse", sha + "^{tree}").strip()
        tree = git(dst, "mktree", input=base_entries + f"040000 tree {sub_tree}\t6-ooo\n").strip()
        link = subprocess.run([hc, "next", prev, tree], check=True, capture_output=True, text=True).stdout.strip()

        original = git(dst, "log", "-1", "--format=%B", sha).rstrip().splitlines()
        coauthors = [l.strip() for l in original if l.strip().lower().startswith("co-authored-by:")]
        kept = [l.rstrip() for l in original
                if not l.strip().lower().startswith(("co-authored-by:", "change-id:"))]
        while kept and not kept[-1]:
            kept.pop()
        quoted = []
        for l in kept:
            quoted += ["  " + w for w in textwrap.wrap(l, 68, break_long_words=False, break_on_hyphens=False)] or [""]
        trailers = "".join(f"{c}\n" for c in coauthors)
        message = (f"{subject}\n\nReplayed from commit {sha} of the\n"
                   f"standalone repository of this project. Its message there:\n\n" + "\n".join(quoted) + "\n\n"
                   f"{trailers}Change-Id: I{link}\n")

        name, email, date = git(dst, "log", "-1", "--format=%an%x00%ae%x00%ad", "--date=raw", sha).strip().split("\0")
        env = dict(os.environ, GIT_AUTHOR_NAME=name, GIT_AUTHOR_EMAIL=email, GIT_AUTHOR_DATE=date)
        parent = git(dst, "commit-tree", tree, "-p", parent, input=message, env=env).strip()
        prev = link

    git(dst, "update-ref", "-d", "refs/replay/standalone")
    print(parent)


if __name__ == "__main__":
    main()
