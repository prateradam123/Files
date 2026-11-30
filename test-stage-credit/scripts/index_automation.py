#!/usr/bin/env python3
"""Index an existing shared test-automation repo, and match its tests to apps.

Usage:
    python3 index_automation.py <automation-repo> --apps orders-service,billing-service,...

Reads every Cucumber feature file and every JUnit or TestNG test class in the repo, and for each
app named in --apps lists the tests that appear to be about it. A test matches an app when the
app's name (or its name without a suffix such as -service, -api or -lambda) appears in the file's
path, in a tag, or in the scenario or test's own text.

Prints JSON:

    apps          for each app: the scenarios and test classes matched, and why each matched
    unmatched     scenarios and test classes that matched no app, for a person or the agent to place
    step_files    step-definition files, with the request paths and settings each one mentions
    summary       counts

For each scenario it also reports: its tags, its steps, how many actions it has (one action is an
acceptance-shaped test, two or more a journey), whether a tag marks it as switched off, whether it
looks like a browser test, and which other apps it mentions.

To help choose which to reuse, each scenario also carries priority_tags (tags such as @smoke or
@critical that the team used to mark what matters most) and same_steps_as (the title of an earlier
scenario for that app with the same steps and different values).

A match on the file's path or a tag is "strong". A match only on the wording is "weak": a short app
name is often an ordinary word, so read weak matches before using them.

Matching on names is a first pass. A scenario about an app that never names it lands in
"unmatched"; read those before concluding an app has no existing tests.
"""
import signal
signal.signal(signal.SIGPIPE, signal.SIG_DFL)  # exit quietly when piped into head
import argparse
import json
import os
import re
import sys
from pathlib import Path

SKIP_DIRS = {".git", "target", "build", "node_modules", ".gradle", ".idea", "out", "bin"}
SUFFIXES = ("-service", "-svc", "-api", "-lambda", "-app", "-function")
OFF_TAGS = {"@wip", "@ignore", "@ignored", "@disabled", "@skip", "@manual", "@broken", "@flaky"}
UI_TAGS = {"@ui", "@browser", "@selenium", "@web", "@frontend"}
PRIORITY_TAGS = {"@smoke", "@sanity", "@critical", "@p0", "@p1", "@happy-path", "@happypath", "@core", "@bvt"}
VALUE = re.compile(r'"[^"]*"|\'[^\']*\'|<[^>]*>|\b\d+(\.\d+)?\b')
UI_CODE = re.compile(r"org\.openqa\.selenium|com\.microsoft\.playwright|WebDriver\b")

FEATURE_TITLE = re.compile(r"^\s*Feature:\s*(.*)$", re.M)
SCENARIO = re.compile(r"^\s*(Scenario Outline|Scenario Template|Scenario|Example):\s*(.*)$", re.M)
STEP = re.compile(r"^\s*(Given|When|Then|And|But|\*)\s+(.*\S)\s*$")
TAG_LINE = re.compile(r"^\s*(@\S+(\s+@\S+)*)\s*$")
TEST_METHOD = re.compile(r"@(?:Test|ParameterizedTest)\b[^;{]*?\b(?:void|[\w<>\[\]]+)\s+(\w+)\s*\(", re.S)
STEP_ANNOTATION = re.compile(r'@(?:Given|When|Then|And|But)\(\s*"((?:[^"\\]|\\.)*)"')
REQUEST_PATH = re.compile(r'"(/[A-Za-z0-9_\-{}/.:]+)"')
SETTING = re.compile(r'(?:getProperty|getenv|getString|getConfig|@Value)\(\s*"?\$?\{?([A-Za-z0-9_.\-]+)')


def read(path):
    try:
        return path.read_text(encoding="utf-8", errors="replace")
    except OSError:
        return ""


def names_for(app):
    """The app's name and looser forms of it, longest first."""
    forms = {app.lower()}
    base = app.lower()
    for suffix in SUFFIXES:
        if base.endswith(suffix):
            base = base[: -len(suffix)]
            forms.add(base)
            break
    for form in list(forms):
        forms.add(form.replace("-", "_"))
        forms.add(form.replace("-", ""))
        forms.add(form.replace("-", " "))
    return sorted((f for f in forms if len(f) >= 4), key=len, reverse=True)


def mentions(text, forms):
    lowered = text.lower()
    return any(re.search(r"(?<![a-z0-9])" + re.escape(form) + r"(?![a-z0-9])", lowered) for form in forms)


def parse_feature(path, rel):
    text = read(path)
    lines = text.splitlines()
    title = FEATURE_TITLE.search(text)
    feature_tags, scenarios, pending_tags, current = [], [], [], None
    seen_feature, section = False, None
    for line in lines:
        tag_line = TAG_LINE.match(line)
        if tag_line:
            pending_tags += tag_line.group(1).split()
            continue
        if not seen_feature and line.strip().startswith("Feature:"):
            seen_feature, feature_tags, pending_tags = True, pending_tags, []
            continue
        if re.match(r"^\s*(Examples|Scenarios):", line):
            # Tags above Examples belong to the outline, not to the scenario that follows.
            if current is not None:
                current["tags"] = sorted(set(current["tags"] + pending_tags))
            pending_tags = []
            continue
        scenario = SCENARIO.match(line)
        if scenario:
            current = {"file": str(rel), "feature": title.group(1).strip() if title else "",
                       "title": scenario.group(2).strip(), "tags": sorted(set(feature_tags + pending_tags)),
                       "steps": [], "actions": 0}
            scenarios.append(current)
            pending_tags, section = [], None
            continue
        step = STEP.match(line)
        if step and current is not None:
            keyword = step.group(1)
            if keyword in ("Given", "When", "Then"):
                section = keyword
            if section == "When":
                current["actions"] += 1
            current["steps"].append(f"{keyword} {step.group(2)}")
    for scenario in scenarios:
        tags = {t.lower() for t in scenario["tags"]}
        scenario["switched_off"] = bool(tags & OFF_TAGS)
        # A browser test by its tags, or by what its steps say they do.
        scenario["browser_test"] = bool(tags & UI_TAGS) or bool(
            re.search(r"\b(browser|selenium|webdriver|playwright|click(s|ed)?)\b", " ".join(scenario.get("steps", [])), re.I))
        scenario["priority_tags"] = sorted(tags & PRIORITY_TAGS)
        # The same steps with different values are one test written several times.
        scenario["_shape"] = tuple(VALUE.sub("#", step.lower()) for step in scenario["steps"])
    return scenarios


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("repo")
    parser.add_argument("--apps", required=True, help="comma-separated app names, as in apps.md")
    args = parser.parse_args()
    repo = Path(args.repo).resolve()
    if not repo.is_dir():
        sys.exit(f"{repo} is not a directory")
    apps = [a.strip() for a in args.apps.split(",") if a.strip()]
    forms = {app: names_for(app) for app in apps}

    scenarios, test_classes, step_files = [], [], []
    for dirpath, dirnames, filenames in os.walk(repo):
        dirnames[:] = [d for d in dirnames if d not in SKIP_DIRS]
        for name in filenames:
            path = Path(dirpath) / name
            rel = path.relative_to(repo)
            if name.endswith(".feature"):
                scenarios += parse_feature(path, rel)
            elif path.suffix in (".java", ".kt", ".groovy"):
                text = read(path)
                patterns = STEP_ANNOTATION.findall(text)
                if patterns:
                    step_files.append({
                        "file": str(rel), "steps_defined": len(patterns),
                        "request_paths": sorted(set(REQUEST_PATH.findall(text)))[:40],
                        "settings_read": sorted(set(SETTING.findall(text)))[:40],
                        "browser_code": bool(UI_CODE.search(text)),
                    })
                elif "@Test" in text or "@ParameterizedTest" in text:
                    methods = TEST_METHOD.findall(text)
                    if methods:
                        test_classes.append({
                            "file": str(rel), "tests": methods[:60],
                            "request_paths": sorted(set(REQUEST_PATH.findall(text)))[:40],
                            "browser_code": bool(UI_CODE.search(text)), "_text": text,
                        })

    result = {"apps": {app: {"scenarios": [], "test_classes": []} for app in apps},
              "unmatched": {"scenarios": [], "test_classes": []}}
    for scenario in scenarios:
        placed = False
        where = {
            "the file's path": scenario["file"],
            "a tag": " ".join(scenario["tags"]),
            "the scenario's text": " ".join([scenario["feature"], scenario["title"]] + scenario["steps"]),
        }
        hits = {app: [label for label, text in where.items() if mentions(text, forms[app])] for app in apps}
        involved = [app for app in apps if hits[app]]
        for app in involved:
            strong = "the file's path" in hits[app] or "a tag" in hits[app]
            entry = dict(scenario, matched_in=hits[app], match="strong" if strong else "weak",
                         other_apps=[a for a in involved if a != app])
            result["apps"][app]["scenarios"].append(entry)
            placed = True
        if not placed:
            result["unmatched"]["scenarios"].append(scenario)
    for test_class in test_classes:
        text = test_class.pop("_text")
        involved = [app for app in apps if mentions(test_class["file"], forms[app]) or mentions(text, forms[app])]
        for app in involved:
            result["apps"][app]["test_classes"].append(dict(test_class, other_apps=[a for a in involved if a != app]))
        if not involved:
            result["unmatched"]["test_classes"].append(test_class)

    # Within each app, point later copies of the same steps at the first one.
    for app_entry in result["apps"].values():
        first_with_shape = {}
        for scenario in app_entry["scenarios"]:
            shape = scenario.pop("_shape", ())
            earlier = first_with_shape.get(shape)
            scenario["same_steps_as"] = earlier if earlier and shape else None
            first_with_shape.setdefault(shape, scenario["title"])
    for scenario in result["unmatched"]["scenarios"]:
        scenario.pop("_shape", None)

    result["step_files"] = step_files
    result["summary"] = {
        "feature_scenarios": len(scenarios),
        "test_classes": len(test_classes),
        "step_definition_files": len(step_files),
        "per_app": {app: {"scenarios": len(v["scenarios"]),
                          "usable_now": sum(1 for s in v["scenarios"] if not s["switched_off"] and not s["browser_test"]),
                          "weak_matches": sum(1 for s in v["scenarios"] if s["match"] == "weak"),
                          "marked_priority": sum(1 for s in v["scenarios"] if s["priority_tags"]),
                          "repeats_of_another": sum(1 for s in v["scenarios"] if s["same_steps_as"]),
                          "test_classes": len(v["test_classes"])} for app, v in result["apps"].items()},
        "unmatched_scenarios": len(result["unmatched"]["scenarios"]),
        "unmatched_test_classes": len(result["unmatched"]["test_classes"]),
    }
    json.dump(result, sys.stdout, indent=2)
    sys.stdout.write("\n")


if __name__ == "__main__":
    main()
