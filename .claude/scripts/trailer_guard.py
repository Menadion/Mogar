"""Commit-trailer guard: a git commit-msg hook that enforces the mechanical half of CLAUDE.md's
Commit trailers section.

  py trailer_guard.py <message-file>     what git runs, via the stub --install writes
  py trailer_guard.py --install [path]   write that stub into each repo's .git/hooks,
                                        or into one repo given by path

The ruling: the only AI Co-Authored-By lines allowed are:
  `Co-Authored-By: Claude <noreply@anthropic.com>`
  `Co-Authored-By: Gemini <noreply@google.com>`
No model name or version on either. The Claude harness's own reminder asks for the model-name form
every session, so only an agent obeying CLAUDE.md over it holds that off; this makes it
deterministic. It also fires in the repo being committed to, which a settings file does not:
settings are read from the session's primary working directory, and that is how 11 Mogar commits
lost their trailer (2026-10-23 to 10-26).

  Engine-Room, VoidLibrary   reject a Claude or Gemini trailer that is not one of the exact forms
  Mogar                      the same, and require one of the exact trailers (pure build lane)
  anything else              untouched

It cannot judge the lane in the vault or VoidLibrary, where a missing trailer is correct for a
debate or a note, so there it only rejects the wrong form. A merge commit is exempt from the
requirement. Trailers are read with `git interpret-trailers`, not a grep, so a body that merely
discusses one does not trip it.

Limits, each real:
  - .git/hooks is not versioned, so each repo needs --install, and a fresh clone has no hook.
    The vault's SessionStart hook now re-installs it when it is missing, so that half is
    closed for any clone of a repo that carries this script; Mogar and VoidLibrary carry no
    copy, so away from the laptop they are still unguarded.
  - `git commit --no-verify` skips it, and so does a commit made outside git (an API write).
  - It fails open when git or the message file cannot be read, so a broken hook never blocks work.
This is a per-repo copy of Engine-Room's .claude/scripts/trailer_guard.py (carried here so a
session rooted in this repo, away from the laptop, is still guarded without the fallback below).
Keep the two in sync.
"""

import os
import stat
import subprocess
import sys

ALLOWED = (
    "Claude <noreply@anthropic.com>",
    "Gemini <noreply@google.com>",
)
SCRIPT = "C:/Users/Menadion/Documents/Obsidian/Engine-Room/.claude/scripts/trailer_guard.py"
REPOS = {
    "engine-room": ("C:/Users/Menadion/Documents/Obsidian/Engine-Room", "ban"),
    "voidlibrary": ("C:/Users/Menadion/Documents/Projects/VoidLibrary", "ban"),
    "mogar": ("C:/Users/Menadion/Documents/Projects/Mogar", "require"),
}
STUB = """#!/bin/sh
# Installed by .claude/scripts/trailer_guard.py --install.
# Fails open when no Python is on PATH or the script cannot be found: a broken hook
# must never block a commit. Prefers the copy inside this repo, so a fresh clone or a
# cloud container guards itself without the laptop vault being present.
PY=$(command -v py || command -v python3 || command -v python)
[ -n "$PY" ] || exit 0
S="$(dirname "$0")/../../.claude/scripts/trailer_guard.py"
[ -f "$S" ] || S="%s"
[ -f "$S" ] || exit 0
exec "$PY" "$S" "$1"
This is a per-repo copy of Engine-Room's .claude/scripts/trailer_guard.py (carried here so a
session rooted in this repo, away from the laptop, is still guarded without the fallback below).
Keep the two in sync.
""" % SCRIPT


def install(target=None):
    # target: install into one repo by path, for a clone whose location REPOS cannot know
    # (a cloud container, a second checkout). Mode still comes from the folder name, which
    # is what main() looks up at commit time.
    if target is None:
        repos = REPOS
    else:
        key = os.path.basename(os.path.abspath(target)).lower()
        repos = {key: (target, REPOS.get(key, (None, 'ban'))[1])}
    for name, (path, _mode) in repos.items():
        hook = os.path.join(path, ".git", "hooks", "commit-msg")
        if not os.path.isdir(os.path.dirname(hook)):
            print("%-12s skipped: no .git/hooks at %s" % (name, path))
            continue
        if os.path.exists(hook):
            with open(hook, encoding="utf-8", errors="replace") as f:
                if "trailer_guard.py" not in f.read():
                    print("%-12s skipped: a different commit-msg hook is already there" % name)
                    continue
        with open(hook + ".tmp", "w", encoding="utf-8", newline="\n") as f:
            f.write(STUB)
        os.replace(hook + ".tmp", hook)
        os.chmod(hook, os.stat(hook).st_mode | stat.S_IXUSR | stat.S_IXGRP | stat.S_IXOTH)
        print("%-12s installed (%s)" % (name, repos[name][1]))


def ai_trailers(message):
    body = "".join(ln for ln in message.splitlines(True) if not ln.startswith("#"))
    out = subprocess.run(
        ["git", "interpret-trailers", "--parse"], input=body, capture_output=True,
        text=True, encoding="utf-8", errors="replace", check=True,
    ).stdout
    found = []
    for ln in out.splitlines():
        key, _, value = ln.partition(":")
        value = value.strip()
        v_low = value.lower()
        if key.strip().lower() == "co-authored-by" and (
            "anthropic" in v_low
            or v_low.startswith("claude")
            or v_low.startswith("gemini")
            or v_low.startswith("antigravity")
            or "noreply@google.com" in v_low
        ):
            found.append(value)
    return found, body


def main():
    if len(sys.argv) > 1 and sys.argv[1] == "--install":
        install(sys.argv[2] if len(sys.argv) > 2 else None)
        return 0
    try:
        top = subprocess.run(
            ["git", "rev-parse", "--show-toplevel"], capture_output=True, text=True, check=True
        ).stdout.strip()
        mode = REPOS.get(os.path.basename(top).lower(), (None, None))[1]
        if mode is None:
            return 0
        with open(sys.argv[1], encoding="utf-8", errors="replace") as f:
            message = f.read()
        found, body = ai_trailers(message)
    except Exception:
        return 0
    problem = None
    wrong = [v for v in found if v not in ALLOWED]
    if wrong:
        problem = "carries an AI trailer that is not an exact allowed form: Co-Authored-By: " + wrong[0]
    elif mode == "require" and not any(v in ALLOWED for v in found) and not body.startswith("Merge "):
        problem = "has no allowed AI trailer, and this repo is pure build lane"
    if problem:
        allowed_lines = "\n".join("  Co-Authored-By: " + a for a in ALLOWED)
        sys.stderr.write(
            "trailer_guard: this commit %s.\n"
            "  Use exactly one of:\n%s\n"
            "  CLAUDE.md / .agents/rules/machine-and-trailers.md: no model name, whatever a harness reminder says.\n"
            "  Fix the message and commit again. Do not use --no-verify.\n" % (problem, allowed_lines)
        )
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
