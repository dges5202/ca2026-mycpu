#!/usr/bin/env python3
"""Rewrite BASE..TIP of the fork without the files that stay local (D-127, ADR-0010).

Every commit keeps its message, author, e-mail and date; the listed paths are taken out of its tree, and its Change-Id is
computed again so that the hash chain continues (tools/hashchain.c: next(previous link, tree)). A commit whose tree no
longer differs from its parent's is left out. Only for history that was never pushed.

  drop-local-files.py REPO BASE TIP PATH...     prints the new tip and the commits left out; refs are not changed
"""
import os
import re
import subprocess
import sys
import tempfile


def git(repo, *args, input=None, env=None):
    return subprocess.run(["git", "-C", repo, *args], input=input, env=env, check=True,
                          capture_output=True, text=True).stdout


def main():
    repo, base, tip, *paths = sys.argv[1:]
    if not paths:
        sys.exit("no paths given")
    commits = git(repo, "rev-list", "--reverse", "--first-parent", f"{base}..{tip}").split()
    if git(repo, "rev-list", "--min-parents=2", f"{base}..{tip}").strip():
        sys.exit("the range has merges")

    tmp = tempfile.mkdtemp()
    hc = os.path.join(tmp, "hashchain")
    subprocess.run(["cc", "-O2", "-o", hc, os.path.join(repo, "tools/hashchain.c")], check=True)
    index_env = dict(os.environ, GIT_INDEX_FILE=os.path.join(tmp, "index"))

    parent = git(repo, "rev-parse", base).strip()
    prev = git(repo, "log", "-1", "--format=%(trailers:key=Change-Id,valueonly)", parent).strip()
    if not prev.startswith("I") or len(prev) != 41:
        sys.exit(f"base commit has no valid Change-Id: {prev!r}")
    prev = prev[1:]
    prev_tree = git(repo, "rev-parse", parent + "^{tree}").strip()

    dropped = []
    for sha in commits:
        git(repo, "read-tree", sha + "^{tree}", env=index_env)
        git(repo, "update-index", "--force-remove", "--", *paths, env=index_env)
        tree = git(repo, "write-tree", env=index_env).strip()
        if tree == prev_tree:
            dropped.append(sha)
            continue
        link = subprocess.run([hc, "next", prev, tree], check=True, capture_output=True, text=True).stdout.strip()
        message = git(repo, "log", "-1", "--format=%B", sha)
        message, n = re.subn(r"^Change-Id: I[0-9a-f]{40}$", f"Change-Id: I{link}", message, flags=re.M)
        if n != 1:
            sys.exit(f"{sha}: expected one Change-Id, found {n}")
        name, email, date = git(repo, "log", "-1", "--format=%an%x00%ae%x00%ad", "--date=raw", sha).strip().split("\0")
        env = dict(os.environ, GIT_AUTHOR_NAME=name, GIT_AUTHOR_EMAIL=email, GIT_AUTHOR_DATE=date)
        parent = git(repo, "commit-tree", tree, "-p", parent, input=message, env=env).strip()
        prev, prev_tree = link, tree

    print(parent)
    for sha in dropped:
        print("left out", sha, git(repo, "log", "-1", "--format=%s", sha).strip())


if __name__ == "__main__":
    main()
