r"""PreToolUse guard for the Bash tool: stop the two shell traps that keep recurring.
(A third job, reminding the agent to announce a delegate.sh call, went with delegate.sh on
2026-12-14.)

  1. A `cd` outside a subshell. It moves the session's primary working directory and the move
     persists, so every later call is rooted in the wrong repo (CLAUDE.md, This machine;
     agent-recurring-mistakes pattern 4: fired three times in one sitting, then again after the
     rule was loaded). Use `git -C <path>`, an absolute path, or `( cd <path> && ... )`.
  2. A command that reads stdin with nothing attached: `cat > file` with no heredoc, `claude -p`
     and `codex exec` with no `<`. It waits until the timeout (120 s) and costs a round trip.

It denies rather than nudges, because a nudge on `cd` arrives after the directory has moved.
The reason text goes back to the agent, which rewrites the command once.

**Except a bare `cd`, which it corrects instead of denying** (2026-12-06). When `cd` or `pushd`
at the top level is the command's only problem, the whole command is wrapped in a subshell,
`(` newline command newline `)`, and returned as `updatedInput` with a note to the agent saying
so. Same result, the working directory does not move, and the retry a deny costs is gone (116
denied attempts in 56 sessions after the deny went in, by failure_count.py). It never returns a
permission decision with the change, so the changed command goes through the normal permission
checks; "allow" would let it skip them. If any other check also fires, it denies as before.
`updatedInput` replaces the whole tool input, so every other field is copied across unchanged.
Only one hook may change a command (the docs do not say which change wins when two do);
claude-mem's PreToolUse hook passes `updatedInput` through but never sets it (checked 17.2.4).

**And a quoted heredoc fed to `py`, `python` or `cat` is moved into a file** (2026-12-06). The Bash
tool collapses `\\` to `\` in the command text on its way to bash (measured: `"a\\nb"` in a
`py - <<'PY'` heredoc printed length 3, not 4), and heredocs of 100+ lines fail to parse about
half the time (10 of 22 since 2026-09-27). The hook sees the command before the collapse, so it
writes each body exactly as written to `%TEMP%/claude-heredoc/<hash>.txt` and puts `< "file"` in
place of `<<'X' ... X`. With a quoted delimiter bash takes the body literally, so the input is the
same. Unquoted heredocs (which expand `$`), a line with two heredocs, and a heredoc with no closing
line are left alone. Files older than a day are removed on the next rewrite. It runs before the
other checks, so a `cd` in the same command is still corrected and a second problem still denied.

**And a device path handed to adb gets its leading slash doubled** (2026-12-20). Git Bash rewrites
an argument starting with `/` into a Windows path before adb.exe sees it, so `adb shell cat
/sdcard/x` asks the device for `C:/Program Files/Git/sdcard/x`, prints nothing and exits 0: the
slip goes unnoticed. `//sdcard/x` passes through and means the same path on Android. Written in
CLAUDE.md and android-emulator-ui-testing since 2026-09-25, and still missed: replayed over every
past Bash call, 27 of 14,788 would have been rewritten, at least 7 of them visibly broken at the
time, one ever recorded in the behavior log. See `rewrite_adb_paths` for exactly what it touches.

It is a text scan, not a shell parser. It strips heredoc bodies, drops quoted text, and treats
`( ... )`, `$( ... )` and backticks as subshells, where `cd` is allowed but the stdin check still
runs. When it cannot parse a command it lets it through: a false positive costs one retry, a
failure of the guard itself must never block work.

Limits, each real:
  - Bash tool only. The PowerShell tool is not covered.
  - Wired in this repo's .claude/settings.json, so it covers sessions rooted in this repo. A
    session rooted in another repo needs the same entry in that repo's settings.
  - A `cd` hidden inside `bash -c "..."` or a script it runs is invisible to a text scan.
  - Cloud containers have no `py`, so there the hook errors without blocking.

This is a per-repo copy of Engine-Room's .claude/scripts/bash_guard.py (carried here so a
session rooted in this repo, away from the laptop, is still guarded). Keep the two in sync.
"""

import hashlib
import json
import os
import re
import sys

SKIP_WORDS = {"if", "then", "do", "else", "elif", "while", "until", "!", "{", "time"}
CLIS = {"claude", "claude.exe", "codex", "codex.cmd", "codex.exe"}

WHY_CD = (
    "A `cd` outside a subshell moves the session's working directory and it stays moved "
    "(CLAUDE.md, This machine). Use `git -C <path>`, an absolute path, or "
    "`( cd <path> && ... )`, then run the command again."
)
WHY_CAT = (
    "`cat >` with no file operand reads stdin and hangs until the timeout. Write the file with "
    "the Write tool, or give cat a heredoc (`cat > f <<'EOF'`)."
)
WHY_CLI = (
    "`claude -p` and `codex exec` read stdin, and with none attached they wait until the "
    "timeout. Add `< /dev/null` (or a heredoc, or a pipe) and run it again."
)


def strip_heredocs(cmd):
    out, end = [], None
    for ln in cmd.split("\n"):
        if end is not None:
            if ln.strip() == end:
                end = None
            continue
        out.append(ln)
        m = re.search(r"(?<!<)<<(?!<)-?\s*(['\"]?)([A-Za-z_][A-Za-z0-9_]*)\1", ln)
        if m:
            end = m.group(2)
    return "\n".join(out)


def split(text):
    """Return (elements, groups): depth-0 command elements as (text, piped_in) with quoted text
    replaced by Q and subshells removed, plus the text of each subshell found."""
    elems, groups = [], []
    cur, piped, i, n = [], False, 0, len(text)

    def flush(next_piped):
        nonlocal cur, piped
        elems.append(("".join(cur), piped))
        cur, piped = [], next_piped

    def matching(start):
        depth, j = 0, start
        while j < n:
            c = text[j]
            if c == "\\":
                j += 2
                continue
            if c in "'\"":
                j = text.find(c, j + 1)
                if j < 0:
                    return n
            elif c == "(":
                depth += 1
            elif c == ")":
                depth -= 1
                if depth == 0:
                    return j
            j += 1
        return n

    while i < n:
        c = text[i]
        if c == "\\":
            i += 2
        elif c in "'\"":
            j = text.find(c, i + 1)
            while c == '"' and j > 0 and text[j - 1] == "\\":
                j = text.find(c, j + 1)
            i = (j if j >= 0 else n - 1) + 1
            cur.append("Q")
        elif c == "`":
            j = text.find("`", i + 1)
            j = n - 1 if j < 0 else j
            groups.append(text[i + 1 : j])
            i = j + 1
            cur.append("Q")
        elif c == "(" or (c == "$" and text[i + 1 : i + 2] == "("):
            start = i if c == "(" else i + 1
            j = matching(start)
            groups.append(text[start + 1 : j])
            i = j + 1
            cur.append("Q")
        elif c == "#" and (not cur or cur[-1] in " \t"):
            j = text.find("\n", i)
            i = n if j < 0 else j
        elif c in ";\n":
            flush(False)
            i += 1
        elif c == "&" and text[i + 1 : i + 2] == "&":
            flush(False)
            i += 2
        elif c == "&" and (text[i - 1 : i] == ">" or text[i + 1 : i + 2] == ">"):
            cur.append(c)
            i += 1
        elif c == "&":
            flush(False)
            i += 1
        elif c == "|" and text[i + 1 : i + 2] == "|":
            flush(False)
            i += 2
        elif c == "|":
            flush(True)
            i += 1
        else:
            cur.append(c)
            i += 1
    flush(False)
    return [(t.strip(), p) for t, p in elems if t.strip()], groups


def words_of(element):
    words = element.split()
    while words and (re.match(r"^[A-Za-z_][A-Za-z0-9_]*=", words[0]) or words[0] in SKIP_WORDS):
        words = words[1:]
    return words


def is_redirect(tok):
    return re.match(r"^(\d*>>?|&>>?|\d*>&\d+)\S*$", tok) is not None


def check(text, allow_cd):
    elems, groups = split(strip_heredocs(text))
    for element, piped in elems:
        words = words_of(element)
        if not words:
            continue
        head = os.path.basename(words[0].replace("\\", "/"))
        if not allow_cd and head in ("cd", "pushd"):
            return WHY_CD
        if piped or "<" in element:
            continue
        if head == "cat":
            rest = words[1:]
            targets = iter(rest)
            only_out = True
            for tok in targets:
                if tok in (">", ">>") or re.match(r"^\d+>>?$", tok):
                    next(targets, None)
                elif not is_redirect(tok):
                    only_out = False
            if only_out and any(is_redirect(t) or t in (">", ">>") for t in rest):
                return WHY_CAT
        elif head in CLIS and (
            (head.startswith("claude") and ("-p" in words or "--print" in words))
            or (head.startswith("codex") and "exec" in words[1:3])
        ):
            return WHY_CLI
    for g in groups:
        why = check(g, True)
        if why:
            return why
    return None


HEREDOC_LINE = re.compile(r"(?<!<)<<(-?)\s*(['\"])([A-Za-z_][A-Za-z0-9_]*)\2")
HEREDOC_USER = re.compile(r"\bpy\b|python|\bcat\b")
HEREDOC_DIR = os.path.join(os.environ.get("TEMP") or os.environ.get("TMP") or os.path.expanduser("~"),
                           "claude-heredoc")
FIXED_HEREDOC = (
    "bash_guard corrected this command: its heredoc body was saved to a file and the command reads "
    "that file instead (`< \"file\"` in place of `<<'X' ... X`). The Bash tool collapses backslashes "
    "in the command text before bash runs it, and long heredocs fail to parse; the saved file keeps "
    "every character as written. Next time write the script with the Write tool and run `py <path>`."
)


def rewrite_heredocs(cmd):
    """Move each quoted-delimiter heredoc fed to py/python/cat into a file, read it back with `<`.

    A quoted delimiter (`<<'X'`) means bash takes the body literally, so `< "file"` holding the same
    text is the same input. Unquoted heredocs expand `$` and are left alone, as is any line with two
    heredocs on it. A heredoc with no closing line leaves the whole command unchanged. Returns the new
    command, or None when nothing was rewritten."""
    lines = cmd.split("\n")
    out, i, changed = [], 0, False
    while i < len(lines):
        ln = lines[i]
        marks = list(HEREDOC_LINE.finditer(ln))
        if len(marks) != 1 or not HEREDOC_USER.search(ln[: marks[0].start()]):
            out.append(ln)
            i += 1
            continue
        m = marks[0]
        tabs, end = m.group(1) == "-", m.group(3)
        body, j = [], i + 1
        while j < len(lines) and (lines[j].lstrip("\t") if tabs else lines[j]) != end:
            body.append(lines[j].lstrip("\t") if tabs else lines[j])
            j += 1
        if j == len(lines):
            return None  # no closing line: do not guess
        text = "\n".join(body) + "\n"
        os.makedirs(HEREDOC_DIR, exist_ok=True)
        path = os.path.join(HEREDOC_DIR, hashlib.sha1(text.encode("utf-8")).hexdigest()[:16] + ".txt")
        with open(path, "w", encoding="utf-8", newline="") as fh:
            fh.write(text)
        out.append(ln[: m.start()] + '< "' + path.replace("\\", "/") + '"' + ln[m.end():])
        i, changed = j + 1, True
    return "\n".join(out) if changed else None


def clean_heredoc_dir():
    """Drop saved heredoc files older than a day; a failure here never matters."""
    try:
        import time
        cutoff = time.time() - 86400
        for name in os.listdir(HEREDOC_DIR):
            p = os.path.join(HEREDOC_DIR, name)
            if os.path.getmtime(p) < cutoff:
                os.remove(p)
    except OSError:
        pass


ADB_HEAD = re.compile(
    r"""(?:^|[;&|(`]|\$\()\s*(?:(?:do|then|else|time|!|\{)\s+)*(?:[A-Za-z_]\w*=\S*\s+)*"""
    r"""(["']?)(?:[^\s;|&"']*?\badb(?:\.exe)?|\$\{?[A-Za-z_]*ADB[A-Za-z_]*\}?)\1(?=\s)""",
    re.IGNORECASE,
)
ADB_DEVICE_ROOTS = ("sdcard", "storage", "data", "system", "vendor", "product", "mnt", "proc",
                    "apex", "odm", "cache", "oem", "config", "acct")
ADB_ROOT_RE = re.compile(r"/(?:%s)(?=[/\s'\"]|$)" % "|".join(ADB_DEVICE_ROOTS))
FIXED_ADB = (
    "bash_guard corrected this command: an adb argument started with a single `/` (`/sdcard/...`), "
    "which Git Bash would have rewritten into `C:/Program Files/Git/sdcard/...` before adb saw it, "
    "so the device would have read nothing and the command would still exit 0. It now reads "
    "`//sdcard/...`, which adb passes through unchanged. Next time write the double slash yourself "
    "(android-emulator-ui-testing)."
)


def rewrite_adb_paths(cmd):
    """Double the leading slash of a device path handed to adb in Git Bash.

    Git Bash rewrites any argument that starts with `/` into a Windows path before a Windows
    program like adb.exe sees it, so `adb shell cat /sdcard/x` reads `C:/Program Files/Git/sdcard/x`
    on the device and prints nothing, with exit 0. `//sdcard/x` is left alone by Git Bash and means
    the same path on Android. Only arguments of a command whose head is adb (`adb`, `adb.exe`, a
    path ending in it, or a variable named like `$ADB`) are touched, only device roots (`/sdcard`,
    `/data`, ...), and only bare arguments or arguments that are wholly one quoted word: a path
    inside a longer quoted string (`shell "cat /sdcard/x"`) is not rewritten by Git Bash and is left
    alone. A command that sets MSYS_NO_PATHCONV is left alone. Returns the new command, or None."""
    if "MSYS_NO_PATHCONV" in cmd:
        return None
    lines, out, end, changed = cmd.split("\n"), [], None, False
    for ln in lines:
        if end is not None:
            if ln.strip() == end:
                end = None
            out.append(ln)
            continue
        hd = re.search(r"(?<!<)<<(?!<)-?\s*(['\"]?)([A-Za-z_][A-Za-z0-9_]*)\1", ln)
        new_ln, pos = ln, 0
        for m in ADB_HEAD.finditer(ln):
            if hd and m.start() > hd.start():
                break
            i = m.end() + (len(new_ln) - len(ln))  # offset from earlier inserts
            if i < pos:
                continue
            n, prev_word = len(new_ln), ""
            while i < n:
                if new_ln[i] in " \t":
                    i += 1
                    continue
                if new_ln[i] in ";|&\n)`":
                    break
                ws = i  # start of a word; find its end, honouring quotes
                while i < n and new_ln[i] not in " \t;|&\n)`":
                    if new_ln[i] in "'\"":
                        close = new_ln.find(new_ln[i], i + 1)
                        while new_ln[i] == '"' and close > 0 and new_ln[close - 1] == "\\":
                            close = new_ln.find('"', close + 1)
                        i = (close if close > 0 else n - 1) + 1
                    else:
                        i += 1
                word = new_ln[ws:i]
                # A redirect target (`> /data/x`) is a host path, never a device one.
                if not re.match(r"^\d*(?:<|>|>>|<<<|&>)$", prev_word):
                    q = word[0] if word[0] in "'\"" else ""
                    body = word[len(q):-1] if q and word.endswith(q) and len(word) > 1 else word
                    if (q == "" or (word.endswith(q) and " " not in body)) \
                            and body.startswith("/") and not body.startswith("//") \
                            and ADB_ROOT_RE.match(body):
                        at = ws + len(q)
                        new_ln = new_ln[:at] + "/" + new_ln[at:]
                        n += 1
                        i += 1
                        changed = True
                prev_word = word
            pos = i
        out.append(new_ln)
        if hd:
            end = hd.group(2)
    return "\n".join(out) if changed else None


FIXED_CD = (
    "bash_guard corrected this command: it had a `cd` outside a subshell, which would have moved "
    "the session's working directory, so the whole command ran wrapped in `( ... )`. The result "
    "is the same and the directory did not move. Next time write `( cd <path> && ... )`, "
    "`git -C <path>`, or an absolute path yourself."
)


def main():
    try:
        data = json.load(sys.stdin)
        tool_input = data.get("tool_input") or {}
        command = tool_input.get("command") or ""
        new, notes = command, []
        rewritten = rewrite_heredocs(command)
        if rewritten is not None:
            new = rewritten
            notes.append(FIXED_HEREDOC)
            clean_heredoc_dir()
        adb_fixed = rewrite_adb_paths(new)
        if adb_fixed is not None:
            new = adb_fixed
            notes.append(FIXED_ADB)
        why = check(new, False)
        # A bare cd as the only problem: correct it instead of denying.
        if why == WHY_CD and check(new, True) is None:
            new = "(\n" + new + "\n)"
            notes.append(FIXED_CD)
            why = None
        if not why and notes:
            fixed = dict(tool_input)
            fixed["command"] = new
            print(json.dumps({"hookSpecificOutput": {
                "hookEventName": "PreToolUse",
                "updatedInput": fixed,
                "additionalContext": "\n\n".join(notes),
            }}))
            return
    except Exception:
        return
    if why:
        print(json.dumps({"hookSpecificOutput": {
            "hookEventName": "PreToolUse",
            "permissionDecision": "deny",
            "permissionDecisionReason": "bash_guard: " + why,
        }}))


if __name__ == "__main__":
    main()
