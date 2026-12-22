#!/usr/bin/env python3
"""Push notes/hackmd/arch2026-term-project.md to the student's HackMD note.

The token is read from $HACKMD_TOKEN or ~/.config/hackmd.token (never from the repo).
First run creates the note (public to read, owner-only write, permalink arch2026-term-project)
and stores its id in notes/hackmd/state.json. Later runs update it.

Safety: an update replaces the whole note, so it stops if the note on HackMD is not the text
that was pushed last time (someone edited it there). Use --pull to take the HackMD text into
the local file first, or --force to overwrite. The development log is append-only: it also
stops if the log in the mirror does not start with the log on HackMD (an older copy pushed
from another branch, or earlier text changed; --force for a correction). It does not create a
second note when state.json is missing (use --create for that).

  scripts/hackmd-push.py            create or update
  scripts/hackmd-push.py --check    show whether local, last push and HackMD agree
  scripts/hackmd-push.py --pull     replace the local file by the HackMD text
"""
import hashlib
import json
import os
import pathlib
import sys
import urllib.request

ROOT = pathlib.Path(__file__).resolve().parent.parent
DOC = ROOT / "notes/hackmd/arch2026-term-project.md"
STATE = ROOT / "notes/hackmd/state.json"
API = "https://api.hackmd.io/v1"
PERMALINK = "arch2026-term-project"


def token():
    t = os.environ.get("HACKMD_TOKEN")
    if not t:
        t = (pathlib.Path.home() / ".config/hackmd.token").read_text().strip()
    return t


def call(method, path, body=None):
    req = urllib.request.Request(
        API + path,
        method=method,
        data=None if body is None else json.dumps(body).encode(),
        headers={"Authorization": "Bearer " + token(), "Content-Type": "application/json"},
    )
    with urllib.request.urlopen(req, timeout=30) as r:
        raw = r.read()
    return json.loads(raw) if raw else {}


def sha(s):
    return hashlib.sha256(s.encode()).hexdigest()


def main():
    args = set(sys.argv[1:])
    state = json.loads(STATE.read_text()) if STATE.exists() else {}
    local = DOC.read_text()

    if "--pull" in args:
        remote = call("GET", "/notes/" + state["id"])["content"]
        DOC.write_text(remote)
        state["sha"] = sha(remote)
        STATE.write_text(json.dumps(state, indent=1) + "\n")
        print("pulled", len(remote), "characters")
        return

    if "--check" in args:
        if "id" not in state:
            print("not created yet")
            return
        remote = call("GET", "/notes/" + state["id"])["content"]
        print("local == last push:", sha(local) == state.get("sha"))
        print("remote == last push:", sha(remote) == state.get("sha"))
        return

    if "id" not in state:
        if "--create" not in args:
            sys.exit("notes/hackmd/state.json is missing (it is local, not in git): copy it from the main work tree, or use --create to make a new note")
        n = call("POST", "/notes", {
            "content": local,
            "readPermission": "guest",
            "writePermission": "owner",
            "commentPermission": "everyone",
            "permalink": PERMALINK,
        })
        state = {"id": n["id"], "url": n.get("publishLink"), "sha": sha(local)}
        STATE.write_text(json.dumps(state, indent=1) + "\n")
        print("created", state["url"])
        return

    remote = call("GET", "/notes/" + state["id"])["content"]
    if sha(remote) != state.get("sha") and "--force" not in args:
        sys.exit("the note on HackMD was edited since the last push; run --pull first (or --force)")
    # the development log is append-only: the new text must start with the log on HackMD
    def log(t):
        return t.split("\n## Development log", 1)[-1].rstrip()
    if not log(local).startswith(log(remote)) and "--force" not in args:
        sys.exit("the development log in the mirror does not start with the one on HackMD: it was changed, or it is an older copy.\n"
                 "take the newest mirror first (git checkout ooo -- 6-ooo/notes/hackmd/arch2026-term-project.md); use --force to correct earlier text")
    if sha(local) == state.get("sha") and sha(remote) == sha(local):
        print("nothing to push")
        return
    call("PATCH", "/notes/" + state["id"], {"content": local})
    state["sha"] = sha(local)
    STATE.write_text(json.dumps(state, indent=1) + "\n")
    print("updated", state.get("url"))


if __name__ == "__main__":
    main()
