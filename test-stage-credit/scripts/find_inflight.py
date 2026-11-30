#!/usr/bin/env python3
"""Find work already in flight in a repo: branches not yet merged that touch a test stage.

Usage:
    python3 find_inflight.py <repo-path> [<repo-path> ...] [--days 30]

Run it on an up-to-date clone (it runs `git fetch` first unless --no-fetch is given, or the clone
has no remote). For each branch that is not merged into the default branch, on the remote or only
in this clone, it looks at which files the branch changes and reports the stages those files
belong to, who last committed, and how long ago.

Prints a JSON list with one entry per repo. A branch is "active" if its last commit is within
--days. "where" says whether the branch is on the remote or only local, and "own" is true for a
branch this skill made (its name starts with test-credit/). Whether a branch has an open pull request
is not known from git: check Bitbucket for the branches listed here.

Only changes under test paths count towards a stage: src/test, src/<anything>Test (for example
src/e2eTest), and test modules such as acceptance-tests. Pipeline and build files count wherever
they are. A branch whose name mentions tests is listed even when no file points to a stage.

A branch is treated as merged, and left out, when the default branch already contains it, or when
`git cherry` shows that every one of its commits has an identical patch on the default branch.
A squash merge or a rebased and edited merge has no identical patches, so such a branch can still
be listed after it was merged: check Bitbucket before treating a listed branch as live work.
A branch git cannot read (for example one with no common history) is listed with its own "error"
field, and the other branches are still reported. In a shallow clone the results are partial, and
"warnings" says so.

Exits 1 if any repo could not be read, with the reason in that repo's "error". A per-branch "error"
does not change the exit status.
"""
import signal
signal.signal(signal.SIGPIPE, signal.SIG_DFL)  # exit quietly when piped into head
import argparse
import json
import re
import subprocess
import sys
from datetime import datetime, timezone
from pathlib import Path

# Which stage a changed file points to. First match wins, so the specific ones come first.
# The test stages apply only to test paths (see is_test_path); pipeline and build files count anywhere.
# "Pact" is matched as a word or a capitalised part of a name (ConsumerPactTest), never inside Impact or Compact.
PATH_RULES = [
    ("e2e", re.compile(r"(^|/)features/e2e/|(^|/)e2e(-tests)?/|E2e|EndToEnd", re.I)),
    ("acceptance", re.compile(r"(^|/)acceptance(-tests)?/|(^|/)features/acceptance/|Acceptance", re.I)),
    ("contract", re.compile(r"(?:^|[^A-Za-z])[Pp]acts?(?![A-Za-z])|Pact(?![a-z])|(?i:(^|/)contracts?/|Contract(Test|IT|Verifier))")),
    ("component", re.compile(r"(^|/)features/component/|(^|/)component/|Component(Test|IT|Steps)|RunComponentIT"
                             r"|testsupport/(FakeHttpService|InMemoryDatabase)", re.I)),
    ("pipeline", re.compile(r"(^|/)Jenkinsfile[^/]*$|\.jenkinsfile$|(^|/)dinghyfile|spinnaker", re.I)),
    ("build", re.compile(r"(^|/)(pom\.xml|build\.gradle(\.kts)?|settings\.gradle(\.kts)?)$")),
    ("unit", re.compile(r"(^|/)src/test/.*(Test|Tests|Spec)\.(java|kt|groovy)$")),
]
STAGE_WORDS = re.compile(r"true-?cd|test-?sight|component|contract|pact|acceptance|e2e|end-to-end|cucumber", re.I)
TEST_STAGES = ("unit", "component", "contract", "acceptance", "e2e")


PATH_RULES_BY_NAME = dict(PATH_RULES)
TEST_STAGE_RULES = [(stage, rule) for stage, rule in PATH_RULES if stage in TEST_STAGES]
NON_TEST_STAGE_RULES = [(stage, rule) for stage, rule in PATH_RULES if stage not in TEST_STAGES]
SOURCE_ONLY = (".java", ".kt")
MERGED_CHECK = ("A branch is left out as merged when the default branch contains it, or when git cherry finds an identical "
                "patch on the default branch for every one of its commits. A squash merge leaves no identical patch, so a "
                "squash-merged branch can still be listed: check Bitbucket for a merged pull request.")


def is_test_path(path):
    """True for src/test, src/<name>Test (e2eTest, integrationTest), and test modules such as acceptance-tests.
    Never for src/main."""
    parts = path.split("/")
    module_is_test = lambda names: any(re.search(r"(^|[-_.])tests?$", part, re.I) for part in names)
    if "src" in parts[:-1]:
        i = parts.index("src")
        if i + 1 >= len(parts) - 1:
            return False
        source_set = parts[i + 1]
        if source_set == "main":
            return False
        return source_set.lower().startswith("test") or bool(re.search(r"tests?$", source_set, re.I)) or module_is_test(parts[:i])
    return module_is_test(parts[:-1])


def stage_of(path):
    """The stage a changed file belongs to, or None."""
    if is_test_path(path):
        for stage, rule in TEST_STAGE_RULES:
            if rule.search(path):
                return stage
    for stage, rule in NON_TEST_STAGE_RULES:
        if stage == "pipeline" and path.endswith(SOURCE_ONLY):
            continue
        if rule.search(path):
            return stage
    return None
STAGE_IN_PIPELINE = {"unit": r"\bunit\b", "component": r"\bcomponent", "contract": r"\b(contract|pact)",
                     "acceptance": r"\bacceptance", "e2e": r"\b(e2e|end[-_ ]to[-_ ]end)"}


def git(repo, *args, check=True):
    done = subprocess.run(["git", "-C", str(repo), *args], capture_output=True, text=True)
    if check and done.returncode != 0:
        raise RuntimeError(done.stderr.strip() or f"git {' '.join(args)} failed")
    return done.stdout.strip()


def default_branch(repo):
    head = git(repo, "symbolic-ref", "--quiet", "refs/remotes/origin/HEAD", check=False)
    if head:
        return head.replace("refs/remotes/", "")
    for name in ("origin/main", "origin/master", "origin/develop", "main", "master", "develop"):
        if git(repo, "rev-parse", "--verify", "--quiet", name, check=False):
            return name
    raise RuntimeError("cannot tell which branch is the default: no main, master or develop, and origin/HEAD is not set")


def scan(repo, days, fetch, own_pattern):
    repo = Path(repo).resolve()
    result = {"repo": repo.name, "path": str(repo), "merged_check": MERGED_CHECK}
    warnings = []
    try:
        if not repo.is_dir() or git(repo, "rev-parse", "--git-dir", check=False) == "":
            raise RuntimeError("not a git repository")
        has_remote = "origin" in git(repo, "remote", check=False).split()
        result["remote"] = "origin" if has_remote else "none: only this clone's own branches can be seen"
        if fetch and has_remote:
            git(repo, "fetch", "--prune", "--quiet", "origin")
        if git(repo, "rev-parse", "--is-shallow-repository", check=False) == "true":
            warnings.append("this is a shallow clone: history is cut off, so merged branches can look unmerged and "
                            "changed files can be wrong. Run `git fetch --unshallow` and run this again.")
        base = default_branch(repo)
        result["default_branch"] = base
        base_short = base.replace("origin/", "", 1)
        now = datetime.now(timezone.utc)
        branches = []
        fmt = "--format=%(refname:short)\t%(committerdate:iso8601-strict)\t%(authorname)\t%(objectname)"
        remote_refs = git(repo, "for-each-ref", "refs/remotes/origin", fmt).splitlines() if has_remote else []
        on_remote = {line.split("\t")[0].replace("origin/", "", 1): line.split("\t")[3] for line in remote_refs}
        # Local branches count too: unpushed work, including this skill's own, is still in flight.
        local_refs = [line for line in git(repo, "for-each-ref", "refs/heads", fmt).splitlines()
                      if on_remote.get(line.split("\t")[0]) != line.split("\t")[3]]
        for line in remote_refs + local_refs:
            name, when, author, _commit = line.split("\t")
            is_local = line in local_refs
            short = name if is_local else name.replace("origin/", "", 1)
            if short == base_short or name in ("origin/HEAD", "origin") or name.endswith("/HEAD"):
                continue
            entry = {"branch": short, "last_commit": when[:10]}
            try:
                # Already merged into the default branch: nothing in flight.
                if subprocess.run(["git", "-C", str(repo), "merge-base", "--is-ancestor", name, base]).returncode == 0:
                    continue
                # Every commit has an identical patch on the default branch (cherry-picked, rebased): merged too.
                # git cherry marks a commit "-" when base has its patch and "+" when it does not.
                cherry = git(repo, "cherry", base, name, check=False).splitlines()
                if cherry and all(c.startswith("-") for c in cherry):
                    continue
                files = [f for f in git(repo, "diff", "--name-only", f"{base}...{name}").splitlines() if f]
                touched = {}
                for path in files:
                    stage = stage_of(path)
                    if stage:
                        touched[stage] = touched.get(stage, 0) + 1
                stages = [s for s in TEST_STAGES if s in touched]
                # A branch that only adds reporting touches no test file. Read what it adds to the pipeline.
                reporting = []
                if "pipeline" in touched:
                    pipeline_files = [f for f in files if stage_of(f) == "pipeline"]
                    # Only lines that look like reporting: an upload, a publish, or a test type being named.
                    added = "\n".join(line[1:] for line in git(repo, "diff", f"{base}...{name}", "--", *pipeline_files).splitlines()
                                      if line.startswith("+") and not line.startswith("+++")
                                      and re.search(r"upload|publish|test.?type|pact.?broker|can-i-deploy", line, re.I))
                    reporting = [s for s in TEST_STAGES if re.search(STAGE_IN_PIPELINE[s], added, re.I)]
                    stages = [s for s in TEST_STAGES if s in stages or s in reporting]
                named_for_tests = bool(STAGE_WORDS.search(name))
                if not stages and not named_for_tests and "pipeline" not in touched:
                    continue  # an ordinary feature branch
                age = (now - datetime.fromisoformat(when)).days
                entry.update({
                    "where": "local only, not pushed" if is_local and short not in on_remote
                             else "local, ahead of or different from the remote" if is_local else "remote",
                    "own": bool(own_pattern.search(short)),
                    "age_days": age,
                    "active": age <= days,
                    "last_author": author,
                    "stages": stages,
                    "reporting_added_for": reporting,
                    "also_touches": sorted(k for k in touched if k not in TEST_STAGES),
                    "files_changed": len(files),
                    "named_for_tests": named_for_tests,
                })
            except (RuntimeError, OSError, ValueError) as error:
                # One unreadable branch (no common history, a bad ref) must not hide the others.
                entry.update({"where": "unknown", "own": bool(own_pattern.search(short)), "age_days": 10 ** 6, "active": False,
                              "stages": [], "error": str(error)[:300]})
                try:
                    age = (now - datetime.fromisoformat(when)).days
                    entry.update({"age_days": age, "active": age <= days})
                except ValueError:
                    pass
            branches.append(entry)
        branches.sort(key=lambda b: b["age_days"])
        result["branches"] = branches
        result["stages_in_flight"] = sorted({s for b in branches if b["active"] for s in b["stages"]})
    except (RuntimeError, OSError, ValueError) as error:
        result["error"] = str(error)
    if warnings:
        result["warnings"] = warnings
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("repos", nargs="+")
    parser.add_argument("--days", type=int, default=30, help="a branch is active if committed to within this many days")
    parser.add_argument("--no-fetch", action="store_true", help="do not run git fetch first")
    parser.add_argument("--own-pattern", default=r"^test-credit/",
                        help="regular expression for the names of branches this skill made; change it when the "
                             "team's own branch naming is used, for example '^feature/ABC-\\d+-\\d+-'")
    args = parser.parse_args()
    results = [scan(repo, args.days, not args.no_fetch, re.compile(args.own_pattern)) for repo in args.repos]
    json.dump(results, sys.stdout, indent=2)
    sys.stdout.write("\n")
    if any("error" in result for result in results):
        sys.exit(1)


if __name__ == "__main__":
    main()
