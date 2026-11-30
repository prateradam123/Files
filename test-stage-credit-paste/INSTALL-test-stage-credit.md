# Install the test-stage-credit skill from pasted text

This hand-over is 6 files:

- `INSTALL-test-stage-credit.md`: this file. Instructions plus a small unpack script.
- `test-stage-credit-part-01-of-05.txt` to `test-stage-credit-part-05-of-05.txt`: the whole skill (65 files) as plain text, split into 5 parts of about 116 KB each. You can read them; each file in the skill starts with a `@@@ SKILL-BUNDLE FILE path=...` line.

## For the person

1. In your work environment, create an empty folder, for example `~/skill-install/`.
2. Paste this file there as `INSTALL-test-stage-credit.md`.
3. Paste each part into its own file with the same name it has here (`test-stage-credit-part-01-of-05.txt` and so on). The order doesn't matter, and neither do the names, as long as every part is there. Each part's first line says which part it is.
4. Ask your agent: "Follow INSTALL-test-stage-credit.md in ~/skill-install/".

If a part goes missing or gets cut off while pasting, the script says which one, so you only re-paste that part.

## For the agent

Goal: rebuild the `test-stage-credit` skill folder from the part files, exactly, and check it.

1. **Pick the target folder.**
   - Claude Code, for one person: `~/.claude/skills/test-stage-credit` (the default).
   - Claude Code, for one repository: `<repo>/.claude/skills/test-stage-credit`.
   - If the user named a place, use that. If they want it on claude.ai, also build a zip (step 3).
2. **Save the script.** Copy the Python block under "Unpack script" below, exactly, into `unpack_skill.py` in the same folder as the parts.
3. **Run it** from that folder.
   ```
   python3 unpack_skill.py --target ~/.claude/skills/test-stage-credit test-stage-credit-part-*.txt
   ```
   - If the target already exists, the script stops. Ask the user before you rerun with `--replace`, which moves the old copy aside to `<target>.bak-<time>` rather than deleting it.
   - For claude.ai, add `--zip test-stage-credit.skill` and tell the user to upload that file where claude.ai lets them add a skill (in its settings).
4. **Read the result.**
   - `OK: 65 files written ... all checksums match` means you're done.
   - `missing part(s) N of 5`: ask the user to paste those parts.
   - `part N ... has no END line`: that part was cut off. Ask the user to paste part N again.
   - `these files changed in transit`: the paste altered some text, for example smart quotes or a dropped character. Ask the user to paste the part holding that file again, ideally from a plain-text source. To find the part, search the parts for `path=<that file>`. Do not fix the files by hand. The skill must match the checksums.
   - Nothing is written until every check passes, so a failed run leaves nothing behind.
5. **Confirm it loads.** Start a new session and check that `test-stage-credit` is listed among the skills. Tell the user the folder path and the file count.

Rules while installing:
- Write only inside the target folder (and the zip, if asked). Do not edit any repository.
- Do not run the skill's scripts against any repository, and do not contact any network. Installing is just unpacking.
- If Python 3 isn't available, say so, and ask before writing 65 files by hand. To do it by hand:
  1. Join the parts in number order, dropping each part's first two lines and its `PART ... END` line.
  2. Each file sits between a `@@@ SKILL-BUNDLE FILE path=...` line and the next `@@@ SKILL-BUNDLE END @@@` line. Write the lines in between.
  3. Add a final newline when that file's `FILE` line says `final_newline=yes`.
  4. Check each file with `sha256sum` against its `sha256=` value.

## What the skill needs after install

It asks for these on first use (its "orientation"), so nothing needs filling in now:
- what your team calls the dashboard, the testing standard, the results service and its upload step. The skill uses plain names, records yours, and can add them to its own description so it's picked up when you use them;
- how long credit lasts after a run, if the dashboard expires it;
- PactFlow access;
- the test environment addresses and credential names;
- how each app deploys.

## Unpack script

```python
#!/usr/bin/env python3
"""Rebuild the test-stage-credit skill folder from its plain-text parts.

Usage:
  python3 unpack_skill.py --target <folder> [--replace] [--zip <out.skill>] <part files...>

  --target <folder>  where the skill goes, e.g. ~/.claude/skills/test-stage-credit
  --replace          if the target exists, move it aside to <target>.bak-<time> first
  --zip <file>       also write a .skill zip (for uploading to claude.ai)
  <part files>       all the test-stage-credit-part-NN-of-MM.txt files, in any order

Nothing is written until every part is present and complete and every file
matches the size and checksum recorded for it. It writes only inside the target
folder (and the zip, if asked).
"""
import hashlib
import os
import re
import shutil
import sys
import time
import zipfile

MARK = "@@@ SKILL-BUNDLE"
PART_RE = re.compile(r"^@@@ SKILL-BUNDLE PART (\d+) of (\d+) @@@$")
FILE_RE = re.compile(
    r"^@@@ SKILL-BUNDLE FILE path=(\S+) bytes=(\d+) sha256=([0-9a-f]{64}) final_newline=(yes|no) @@@$"
)


def fail(msg):
    sys.exit(f"FAILED: {msg}")


def read_lines(path):
    # Pasting can turn line endings into CRLF; undo that.
    text = open(path, encoding="utf-8-sig").read()
    return text.replace("\r\n", "\n").replace("\r", "\n").split("\n")


def join_parts(paths):
    parts, total = {}, None
    for p in paths:
        lines = read_lines(p)
        first = next((i for i, l in enumerate(lines) if l.strip()), None)
        m = PART_RE.match(lines[first].strip()) if first is not None else None
        if not m:
            fail(f"{p}: does not start with a PART line; is it one of the parts?")
        n, of = int(m.group(1)), int(m.group(2))
        total = total or of
        if of != total:
            fail(f"{p}: says 'of {of}' but other parts say 'of {total}'; parts from two different builds?")
        end = f"{MARK} PART {n} of {of} END @@@"
        try:
            last = max(i for i, l in enumerate(lines) if l.strip() == end)
        except ValueError:
            fail(f"part {n} ({p}) has no END line: the paste was cut off")
        if n in parts:
            fail(f"part {n} given twice")
        body = lines[first + 1 : last]
        if body and body[0].startswith("# Part "):
            body = body[1:]  # the human-readable comment under the PART line
        parts[n] = body
    missing = [str(i) for i in range(1, (total or 0) + 1) if i not in parts]
    if missing:
        fail(f"missing part(s) {', '.join(missing)} of {total}")
    out = []
    for i in range(1, total + 1):
        out.extend(parts[i])
    return out


def parse(lines):
    start = next((i for i, l in enumerate(lines) if l.startswith(f"{MARK} START")), None)
    if start is None:
        fail("no START line in part 1")
    expected = int(re.search(r"files=(\d+)", lines[start]).group(1))
    files, i = [], start + 1
    while i < len(lines):
        fm = FILE_RE.match(lines[i].rstrip())
        if fm:
            path, size, sha, final_nl = fm.group(1), int(fm.group(2)), fm.group(3), fm.group(4)
            j = i + 1
            while j < len(lines) and lines[j].rstrip() != f"{MARK} END @@@":
                j += 1
            if j == len(lines):
                fail(f"{path}: no END line")
            body = "\n".join(lines[i + 1 : j]) + ("\n" if final_nl == "yes" else "")
            files.append((path, size, sha, body.encode("utf-8")))
            i = j + 1
        else:
            i += 1
    if not any(l.startswith(f"{MARK} FINISH") for l in lines):
        fail("no FINISH line in the last part")
    if len(files) != expected:
        fail(f"bundle says {expected} files, found {len(files)}")
    return files


def safe_path(root, rel):
    if rel.startswith("/") or ".." in rel.split("/"):
        fail(f"unsafe path in bundle: {rel}")
    return os.path.join(root, *rel.split("/"))


def main():
    args = sys.argv[1:]

    def take(flag, has_value):
        if flag not in args:
            return None
        i = args.index(flag)
        val = args[i + 1] if has_value else True
        del args[i : i + (2 if has_value else 1)]
        return val

    target = take("--target", True)
    zip_out = take("--zip", True)
    replace = take("--replace", False)
    if not target or not args:
        sys.exit(__doc__)
    target = os.path.expanduser(target)

    files = parse(join_parts(args))

    bad = [f"{p} (expected {size} bytes, got {len(d)})" for p, size, sha, d in files
           if len(d) != size or hashlib.sha256(d).hexdigest() != sha]
    if bad:
        fail("these files changed in transit (the paste altered them):\n  " + "\n  ".join(bad))

    for path, _, _, data in files:
        safe_path(target, path)
        if path.endswith(".py"):
            try:
                compile(data, path, "exec")  # syntax check only; writes nothing
            except SyntaxError as e:
                fail(f"{path} does not compile: {e}")

    if os.path.exists(target):
        if not replace:
            fail(f"{target} already exists; rerun with --replace to move it aside first")
        backup = f"{target}.bak-{time.strftime('%Y%m%d-%H%M%S')}"
        shutil.move(target, backup)
        print(f"moved the existing skill to {backup}")

    for path, _, _, data in files:
        dest = safe_path(target, path)
        os.makedirs(os.path.dirname(dest), exist_ok=True)
        with open(dest, "wb") as fh:
            fh.write(data)

    head = open(os.path.join(target, "SKILL.md"), encoding="utf-8").read(400)
    if not head.startswith("---") or "name: test-stage-credit" not in head:
        fail("SKILL.md has no front matter naming test-stage-credit")

    if zip_out:
        with zipfile.ZipFile(zip_out, "w", zipfile.ZIP_DEFLATED) as z:
            for path, _, _, data in files:
                z.writestr(f"test-stage-credit/{path}", data)
        print(f"wrote {zip_out}")

    print(f"OK: {len(files)} files written to {target}, all checksums match")


if __name__ == "__main__":
    main()
```
