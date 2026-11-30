#!/usr/bin/env python3
# test-credit harness v2
"""Report how far a repository's copy of the harness (component and post-deploy) has drifted from the skill's current one.

For each repository path given, finds the files that are copies of shipped harness files (same file name, or a
renamed class that still carries the stamp) and says, per file, whether it differs from the skill's copy beyond
the lines marked ADAPT and the package line. Prints JSON; changes nothing.

    harness_drift.py REPO [REPO ...] [--skill-dir DIR] [--fail-on-drift]

A copy is recognised by the stamp "test-credit harness vN" in its first lines, or, for a copy made before stamps
existed, by being a shipped file name inside a Maven module that has a RunAcceptanceTest.java or RunE2eTest.java.
Files whose first lines say "ADAPT: this whole file" (the environment files) are adapted by design and never
reported as differing. Imports and the glue string that name the harness package are compared after the
package is replaced by a placeholder, and a class renamed after the app (AppClient to ClaimsClient) is compared
under its shipped name.

Statuses: same; differs (code changed: look at the diff); comments-differ (only comments differ, usually a newer
skill copy: not drift); older-variant (javax in place of jakarta and the lines the shipped file marks OLDER swapped,
as on Spring Boot 2.7: not drift); adapted-by-design (Dependencies.java, README.md, environment files). Where the
skill ships two files of one name (SqsDependency.java and boot2/SqsDependency.java), the copy is compared with the
one it is most like.
"""
import argparse
import signal
import difflib
import json
import os
import re
import sys

STAMP = re.compile(r"test-credit harness v(\d+)")
PACKAGE = re.compile(r"^\s*package\s+([\w.]+)\s*;")
SKIP_DIRS = {".git", "target", "node_modules", "build", ".gradle", ".idea"}
TEXT_SUFFIXES = (".java", ".xml", ".properties", ".feature", ".md")
RETIRED = {"Api.java": "replaced by support/AppClient, ServiceClient and TestEnvironment",
           "SendsOnceRequestFactory.java": "replaced by REST Assured in the component AppClient"}
NOT_REQUIRED_AREAS = {"component-optional", "build"}
PER_APP = {"Dependencies.java", "README.md"}
# Files every app with that part installed must have; the rest (a database manager, S3, examples) are left out
# when the app does not need them, as the recipe says.
REQUIRED = {"RunComponentIT.java", "ComponentTestConfiguration.java", "Dependencies.java", "AppClient.java",
            "ScenarioContext.java", "TheAppsOwnSettings.java", "Dependency.java",
            "RunAcceptanceTest.java", "RunE2eTest.java", "TestEnvironment.java", "RunGate.java", "Cleanup.java",
            "Unique.java", "Http.java", "pom.xml"}   # a list of this app's own dependencies: different in every app by design
EXAMPLES = {"PolicySteps.java", "smoke.feature"}


def area(rel):
    """The part of the starter code a shipped file belongs to: its first folder."""
    return rel.split(os.sep)[0]


def read(path):
    try:
        with open(path, encoding="utf-8") as f:
            return f.read()
    except (OSError, UnicodeDecodeError):
        return None


def stamp_of(text):
    for line in text.splitlines()[:5]:
        m = STAMP.search(line)
        if m:
            return int(m.group(1))
    return None


def walk(root):
    for dirpath, dirnames, filenames in os.walk(root):
        dirnames[:] = sorted(d for d in dirnames if d not in SKIP_DIRS)
        for name in sorted(filenames):
            if name.endswith(TEXT_SUFFIXES):
                yield os.path.join(dirpath, name)


def package_root(text):
    """The harness package of a Java file: its own package without a trailing .support or .steps."""
    for line in text.splitlines():
        m = PACKAGE.match(line)
        if m:
            pkg = m.group(1)
            return re.sub(r"\.(support|steps)$", "", pkg)
    return None


def normalise(text, root, renames):
    """The lines that count when comparing: ADAPT lines and the package line dropped, harness package masked."""
    keep = []
    # The properties list in ComponentTestConfiguration is this app's own by design.
    text = re.sub(r",\s*properties\s*=\s*\{.*?\}\s*\)", ")", text, flags=re.S)
    for line in text.splitlines():
        if "ADAPT" in line or PACKAGE.match(line) or STAMP.search(line) or line.startswith("import "):
            continue
        if root:
            line = line.replace(root, "<PKG>")
        for theirs, ours in renames.items():
            line = re.sub(r"\b%s\b" % re.escape(theirs), ours, line)
            lower = lambda s: s[:1].lower() + s[1:]
            line = re.sub(r"\b%s\b" % re.escape(lower(theirs)), lower(ours), line)   # its bean method and fields
        keep.append(line.rstrip())
    return keep


def load_shipped(skill_dir):
    shipped = {}
    for path in walk(skill_dir):
        text = read(path)
        if text is None:
            continue
        name = os.path.basename(path)
        shipped.setdefault(name, []).append({"path": path, "rel": os.path.relpath(path, skill_dir), "text": text,
                                             "stamp": stamp_of(text)})
    return shipped


def module_roots(repo):
    """Directories with a pom.xml and a RunAcceptanceTest.java or RunE2eTest.java below them."""
    roots = []
    for path in walk(repo):
        if os.path.basename(path) in ("RunAcceptanceTest.java", "RunE2eTest.java"):
            d = os.path.dirname(path)
            while d.startswith(repo) and d != os.path.dirname(repo):
                if os.path.exists(os.path.join(d, "pom.xml")):
                    if d not in roots:
                        roots.append(d)
                    break
                d = os.path.dirname(d)
    return roots


def component_dirs(repo):
    """Folders holding a copy of the component harness: the folder of each ComponentTestConfiguration.java."""
    return sorted({os.path.dirname(p) for p in walk(repo) if os.path.basename(p) == "ComponentTestConfiguration.java"})


def pick(candidates, path, areas=None, text=None):
    """Of several shipped files with one name, the one from the same part of the starter code (the component AppClient
    is not the post-deploy AppClient), and then the one in a folder of the same name (the two smoke.feature files).
    Where several still fit (SqsDependency.java and boot2/SqsDependency.java), the one most like the repo's copy."""
    if areas:
        candidates = [c for c in candidates if area(c["rel"]) in areas] or []
    parent = os.path.basename(os.path.dirname(path))
    java = path.endswith(".java") or path.endswith("pom.xml")   # their folders are named after the app; the rest keep theirs
    fits = [c for c in candidates if java or os.path.basename(os.path.dirname(c["path"])) == parent]
    if len(fits) > 1 and text is not None:
        fits.sort(key=lambda c: -difflib.SequenceMatcher(None, text, c["text"], autojunk=False).ratio())
    return fits[0] if fits else None


def find_renames(repo_files, shipped):
    """Stamped Java files with a name the skill does not ship, matched to the most similar shipped file in the same folder kind."""
    renames = {}
    for path, text in repo_files:
        name = os.path.basename(path)
        if name in shipped or not name.endswith(".java") or stamp_of(text) is None:
            continue
        folder = os.path.basename(os.path.dirname(path))
        best, best_ratio = None, 0.0
        for sname, entries in shipped.items():
            for e in entries:
                if not sname.endswith(".java") or os.path.basename(os.path.dirname(e["path"])) != folder:
                    continue
                ratio = difflib.SequenceMatcher(None, text, e["text"], autojunk=False).quick_ratio()
                if ratio > best_ratio:
                    best, best_ratio = sname, ratio
        if best and best_ratio > 0.7:
            renames[name[:-5]] = best[:-5]
    return renames


def compare(path, text, entry, renames):
    root = package_root(text)
    ours = normalise(entry["text"], package_root(entry["text"]), {})
    theirs = normalise(text, root, renames)
    if "ADAPT: this whole file" in "\n".join(text.splitlines()[:8]) or os.path.basename(path) in PER_APP:
        return "adapted-by-design", []
    if ours == theirs:
        return "same", []
    diff = [d for d in difflib.unified_diff(ours, theirs, "skill", "repo", n=0, lineterm="")
            if not d.startswith(("---", "+++", "@@"))]
    if code_only(ours) == code_only(theirs):
        return "comments-differ", diff[:20]
    if older_variant(ours, theirs):
        return "older-variant", diff[:20]
    return "differs", diff[:20]


def code_only(lines):
    """The lines with comments removed: a newer skill copy that only rewords comments is not drift."""
    out = []
    in_block = False
    for line in lines:
        s = line.strip()
        if in_block:
            if "*/" in s:
                in_block = False
            continue
        if s.startswith("/*") and "*/" not in s:
            in_block = True
            continue
        s = re.sub(r"/\*.*?\*/", "", s)
        s = re.sub(r"\s//.*$", "", s) if not s.startswith("//") else ""
        if s.startswith("*") or s.startswith("#") or not s.strip():
            continue
        out.append(s.strip())
    return out


def older_variant(ours, theirs):
    """True if the repo's copy is the file's variant for an older Spring Boot: javax in place of jakarta, and every
    other changed code line one the shipped file marks OLDER."""
    javax = lambda lines: [l.replace("jakarta.", "javax.") for l in lines]
    ours_code, theirs_code = code_only(javax(ours)), code_only(javax(theirs))
    marked = {re.sub(r"\s//.*$", "", re.sub(r"/\*.*?\*/", "", l)).strip() for l in javax(ours) if "OLDER" in l}
    removed = added = 0
    for d in difflib.unified_diff(ours_code, theirs_code, n=0, lineterm=""):
        if d.startswith(("---", "+++", "@@")):
            continue
        if d.startswith("+"):
            added += 1
        elif d[1:].strip() in marked:
            removed += 1
        else:
            return False
    return removed > 0 and added == removed   # each marked line swapped for its older form, nothing added


def scan(repo, shipped, current):
    repo = os.path.abspath(repo)
    result = {"repo": repo, "stamps_found": [], "current": current, "files": [], "retired": [], "missing": []}
    if not os.path.isdir(repo):
        result["error"] = "not a directory"
        return result
    roots = module_roots(repo)
    components = component_dirs(repo)
    repo_files = []
    for path in walk(repo):
        text = read(path)
        if text is not None:
            repo_files.append((path, text))
    renames = find_renames(repo_files, shipped)
    result["renamed_classes"] = renames
    stamps = set()
    for path, text in repo_files:
        name = os.path.basename(path)
        stamp = stamp_of(text)
        in_post_deploy = any(path.startswith(r + os.sep) for r in roots)
        in_component = any(path.startswith(d + os.sep) for d in components)
        in_module = in_post_deploy or in_component
        areas = {"acceptance-tests"} if in_post_deploy else {"component", "component-optional"} if in_component else None
        if name in RETIRED and in_module:
            result["retired"].append({"path": os.path.relpath(path, repo), "why": RETIRED[name]})
            continue
        stem = name[:-5] if name.endswith(".java") else None
        shipped_name = renames.get(stem, stem) + ".java" if stem in renames else name
        if shipped_name not in shipped or not (stamp is not None or in_module):
            continue
        entry = pick(shipped[shipped_name], path, areas, text)
        if entry is None:
            continue
        if stamp is not None:
            stamps.add(stamp)
        status, diff = compare(path, text, entry, renames)
        item = {"path": os.path.relpath(path, repo), "shipped": entry["rel"], "stamp": stamp,
                "status": status}
        if stamp is not None and stamp != current:
            item["stale_stamp"] = True
        if diff:
            item["diff"] = diff
        result["files"].append(item)
    if result["files"]:
        seen = {f["shipped"] for f in result["files"]}
        everything = {e["rel"] for entries in shipped.values() for e in entries}
        # Missing only counts in a part of the starter code this repo has installed (the post-deploy module, the
        # component files), and never for optional stand-ins, build examples or example step classes.
        installed = {area(rel) for rel in seen}
        result["missing"] = sorted(rel for rel in everything - seen
                                   if area(rel) in installed and area(rel) not in NOT_REQUIRED_AREAS
                                   and os.path.basename(rel) in REQUIRED)
    result["stamps_found"] = sorted(stamps)
    result["stamp"] = (max(stamps) if stamps else None)
    result["summary"] = {"files": len(result["files"]),
                         "differs": sum(1 for f in result["files"] if f["status"] == "differs"),
                         "no_stamp": sum(1 for f in result["files"] if f["stamp"] is None),
                         "retired": len(result["retired"]), "missing": len(result["missing"])}
    return result


def main(argv=None):
    signal.signal(signal.SIGPIPE, signal.SIG_DFL)   # exit quietly when piped into head
    here = os.path.dirname(os.path.abspath(__file__))
    ap = argparse.ArgumentParser(description="Report drift of a repository's copy of the test-credit post-deploy harness "
                                             "from the skill's current copy. Prints JSON.")
    ap.add_argument("repos", nargs="+", metavar="REPO", help="repository path(s) to check")
    ap.add_argument("--skill-dir", default=os.path.join(here, "..", "assets", "harness"),
                    help="the skill's shipped harness folder (default: next to this script)")
    ap.add_argument("--fail-on-drift", action="store_true",
                    help="exit 1 if any repo has a differing file, an old or missing stamp, or a retired file")
    args = ap.parse_args(argv)
    skill_dir = os.path.abspath(args.skill_dir)
    if not os.path.isdir(skill_dir):
        print("skill harness folder not found: " + skill_dir, file=sys.stderr)
        return 2
    shipped = load_shipped(skill_dir)
    versions = {e["stamp"] for entries in shipped.values() for e in entries if e["stamp"] is not None}
    current = max(versions) if versions else None
    reports = [scan(r, shipped, current) for r in args.repos]
    json.dump({"skill_dir": skill_dir, "current": current, "repos": reports}, sys.stdout, indent=2)
    print()
    if args.fail_on_drift:
        for r in reports:
            s = r.get("summary", {})
            if r.get("error") or s.get("differs") or s.get("no_stamp") or s.get("retired") or \
                    any(f.get("stale_stamp") for f in r["files"]):
                return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
