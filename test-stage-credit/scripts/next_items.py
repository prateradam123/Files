#!/usr/bin/env python3
"""Decide what a test-credit campaign should work on next.

Usage:
    python3 next_items.py <working-folder>
    python3 next_items.py -h | --help

Reads three files from the working folder (UTF-8, with or without a byte order mark):

    matrix.md      the campaign matrix: what the team decided to do, and where each piece stands
    campaign.md    the campaign's settings
    dashboard.md   optional: the latest snapshot of the credit dashboard, in its own words

The campaign matrix is not a copy of the dashboard. A stage cell is blank when that stage is not
part of the campaign, whether because the dashboard already shows it as met, because it is descoped,
or because the team chose to leave it. Otherwise it holds one of the campaign's words (markdown,
links and HTML around the word are ignored; the word must stand alone, so PROPOSED is not PR):

    MISSING            to do: no tests of this kind exist
    WIRING             to do: tests exist, but nothing reports them to the dashboard
    PR <link>          a pull request from this campaign is open
    MERGED             merged; waiting for the dashboard to show the credit
    TAKEN <branch>     someone outside the campaign is already on it; the app is left alone
    BLOCKED            cannot progress; the reason is in Notes
    N/A?               appears not to apply; waiting on a decision
    DONE               finished and confirmed

Prints JSON:

    next                    work items to start now, in order
    resume                  apps this campaign claimed itself, whose claim has gone stale: a run
                            that died. Pick the work up again from the app's branch and notes.
                            They do not use up open slots
    slots, run_at_once      how many more apps may be in progress, and how many agents at once
    open_prs, claimed       apps in progress
    taken_outside_campaign  apps with a TAKEN cell
    waiting_on_people       cells marked BLOCKED or N/A?
    finished_apps           apps whose every campaign cell is DONE
    counts                  how many campaign cells are in each state
    unrecognised            cells whose text is none of the words above. Check this first: the app
                            is withheld from `next` until the cell is fixed, and matrix_from_page.py
                            refuses to copy a page that has one
    warnings                things to fix in the files: an unknown setting, a missing stage column,
                            work in a column that no slice in `order` covers, a blank pilot_apps

and, when dashboard.md is present:

    confirm_done            campaign cells the dashboard now shows as met: check, then mark DONE
    gaps_not_in_campaign    stages the dashboard shows as not met that the campaign leaves blank
    beyond_credit           campaign cells for stages the dashboard has descoped or exempted
    done_but_dashboard_disagrees   cells the campaign calls DONE that the dashboard shows as not met
    dashboard_counts        the dashboard's own statuses, counted

With work_unit "app" (the default) a work item is one app:

    wiring   every WIRING stage of that app: small, and done first across all apps
    app      everything MISSING for that app, walked through in order by one agent

With work_unit "slice" each of wiring, unit, component, post-deploy, contract and migration is its
own item.

The matrix may have a sixth column, "migration", for moving an app's tests out of a shared
automation repo. It uses the same words (TODO or MISSING for still to do, then PR, BLOCKED, DONE),
and by default comes last, after the work that earns credit.

Rules: an app in progress (open PR or claimed) gets no new work; no more than max_open_prs apps are
in progress; until pilot_done is yes, only pilot apps are picked; if paused is yes, nothing is.
Claims go in a "Claimed by" column as "<claim_name> <date and time in UTC>", for example
"test-credit-agent 2026-01-15T14:05Z"; claim_name is a setting and defaults to test-credit-agent. Claims
older than claim_expires_hours are listed as stale; a stale claim that starts with claim_name is the
campaign's own, and is listed under resume. Anyone else's stale claim is never resumed.
"""
import signal
signal.signal(signal.SIGPIPE, signal.SIG_DFL)  # exit quietly when piped into head
import difflib
import html
import json
import re
import sys
from datetime import datetime, timedelta, timezone
from pathlib import Path

# The five test stages, and "migration": moving an app's tests out of a shared automation repo.
STAGES = ["unit", "component", "contract", "acceptance", "e2e", "migration"]
WORDS = ["MISSING", "WIRING", "PR", "MERGED", "TAKEN", "BLOCKED", "N/A?", "DONE"]
# Words from earlier versions of this skill, still understood.
OLD_WORDS = {"CREDITED": "DONE", "IN PLACE": "DONE", "EXEMPT": "", "TODO WIRING": "WIRING", "TODO": "MISSING"}
OPEN = ("MISSING", "WIRING", "PR", "MERGED", "TAKEN", "BLOCKED", "N/A?")
UNRECOGNISED = "UNRECOGNISED"
SLICE_CELLS = {
    "unit": ["unit"],
    "component": ["component"],
    "post-deploy": ["acceptance", "e2e"],
    "contract": ["contract"],
    "migration": ["migration"],
}
DEFAULTS = {
    "max_open_prs": "5",
    "pilot_apps": "",
    "pilot_done": "no",
    "order": "wiring, unit, component, post-deploy, contract, migration",
    "skip_apps": "",
    "claim_expires_hours": "24",
    "claim_name": "test-credit-agent",
    "paused": "no",
    "work_unit": "app",
    "max_parallel_agents": "2",
    "pr_per": "stage",
    "own_app_changes": "trigger",
    "hold_stages": "",
    "items_per_run": "",
    "dashboard_done": "",
    "dashboard_exempt": "",
    "tracker": "",
}
CLAIM_TIME = re.compile(r"(\d{4}-\d{2}-\d{2})[T ](\d{2}:\d{2})")


def clean_text(text):
    """A cell or value without markdown, links, HTML or status macros around it."""
    text = html.unescape(text)
    text = re.sub(r"\{status[^}]*?title=([^|}]*)[^}]*\}", r"\1", text)
    text = re.sub(r"<[^>]*>", "", text)
    text = re.sub(r"!?\[([^\]]*)\]\([^)]*\)", r"\1", text)
    text = re.sub(r"[*`~\[\]]+", "", text)
    text = re.sub(r"(?<!\w)_+|_+(?!\w)", "", text)
    return " ".join(text.replace(" ", " ").split())


def leads_with(text, word):
    """True if text starts with the whole word: PR in PR #4 and PR#4, not in PROPOSED."""
    if not text.startswith(word):
        return False
    rest = text[len(word):]
    return rest == "" or not (rest[0].isalnum() or rest[0] == "_")


def state_of(cell):
    """Return the campaign word a cell starts with, "" for a blank cell, or None if unrecognised."""
    text = clean_text(cell).upper()
    if text in ("", "-", "—", "–"):
        return ""
    for old, new in sorted(OLD_WORDS.items(), key=lambda item: -len(item[0])):
        if leads_with(text, old):
            return new
    for word in WORDS:
        if leads_with(text, word):
            return word
    return None


def stage_columns(columns):
    """{stage: column key} for the stage columns a header row has. A header such as "Unit tests"
    or "Acceptance (post-deploy)" is read as the stage its first word names."""
    found = {}
    for stage in STAGES:
        for column in columns:
            if column == stage or (column.startswith(stage) and not column[len(stage)].isalnum()):
                found[stage] = column
                break
    return found


def read_table(path):
    """Return ({app: {column: cell text}}, [columns]) from the first table whose header starts with App."""
    rows, columns = {}, None
    for line in path.read_text(encoding="utf-8-sig").splitlines():
        if not line.strip().startswith("|"):
            if columns and rows:
                break
            continue
        cells = [c.strip() for c in line.strip().strip("|").split("|")]
        if columns is None:
            if cells and clean_text(cells[0]).lower() == "app":
                columns = [clean_text(c).lower() for c in cells]
            continue
        if set("".join(cells)) <= set("-: "):
            continue
        row = dict(zip(columns, cells))
        app = clean_text(row.get("app", ""))
        if app:
            rows[app] = row
    return rows, columns or []


def read_settings(path, warnings):
    settings = dict(DEFAULTS)
    if not path.exists():
        return settings
    in_settings, has_section = True, False
    lines = path.read_text(encoding="utf-8-sig").splitlines()
    has_section = any(re.match(r"^#{1,6}\s*settings\s*$", line, re.I) for line in lines)
    if has_section:
        in_settings = False
    for line in lines:
        heading = re.match(r"^#{1,6}\s*(.*?)\s*$", line)
        if heading:
            in_settings = heading.group(1).lower() == "settings" if has_section else True
            continue
        match = re.match(r"^\s*([A-Za-z_][A-Za-z0-9_-]*)\s*:\s*(.*?)\s*$", line)
        if not match:
            continue
        key, value = match.group(1).lower(), clean_text(match.group(2))
        if key in DEFAULTS:
            settings[key] = value
        elif in_settings and has_section:
            close = difflib.get_close_matches(key, list(DEFAULTS), n=1)
            hint = f" (did you mean {close[0]}?)" if close else ""
            warnings.append(f"campaign.md: unknown setting '{key}'{hint}; it is ignored.")
    return settings


def as_list(value):
    return [item.strip() for item in value.split(",") if item.strip()]


def flag(settings, key, yes_words, warnings):
    """A yes/no setting: only its first word counts, so 'yes (until Monday)' is yes."""
    first = (settings[key].split() or [""])[0].strip(".,;:").lower()
    if first in yes_words:
        return True
    if first not in ("", "no", "false", "n", "off"):
        warnings.append(f"campaign.md: {key} is '{settings[key]}'; only yes or no is understood, so it is treated as no.")
    return False


def number(settings, key):
    match = re.match(r"\s*(\d+(?:\.\d+)?)", settings[key])
    if not match:
        sys.exit(f"campaign.md {key} must be a number.")
    return float(match.group(1))


def main():
    if len(sys.argv) == 2 and sys.argv[1] in ("-h", "--help"):
        print(__doc__)
        sys.exit(0)
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    folder = Path(sys.argv[1])
    if not (folder / "matrix.md").exists():
        sys.exit(f"No matrix.md in {folder}. Plan the campaign first.")
    warnings = []
    rows, columns = read_table(folder / "matrix.md")
    if not rows:
        sys.exit("matrix.md has no table starting with an App column.")
    colmap = stage_columns(columns)
    for stage in STAGES:
        if stage not in colmap:
            warnings.append(f"matrix.md has no '{stage}' column, so every {stage} cell is read as blank (not in the campaign).")
    settings = read_settings(folder / "campaign.md", warnings)

    order = [clean_text(s).lower() for s in as_list(settings["order"])]
    unknown = [s for s in order if s != "wiring" and s not in SLICE_CELLS]
    if unknown:
        sys.exit(f"campaign.md order has unknown slices: {unknown}")
    work_unit = settings["work_unit"].lower()
    if work_unit not in ("app", "slice"):
        sys.exit("campaign.md work_unit must be app or slice.")
    pr_per = settings["pr_per"].lower()
    if pr_per not in ("stage", "app"):
        sys.exit("campaign.md pr_per must be stage or app.")
    own_app_changes = settings["own_app_changes"].lower()
    if own_app_changes not in ("propose", "read-only", "trigger", "all"):
        sys.exit("campaign.md own_app_changes must be propose, read-only, trigger or all.")
    pilot_apps = as_list(settings["pilot_apps"])
    pilot_done = flag(settings, "pilot_done", ("yes", "true", "done", "y"), warnings)
    skip_apps = set(as_list(settings["skip_apps"]))
    # Stages that cannot be worked on yet, for example because nothing is known about how they earn credit.
    # A slice name such as post-deploy holds the stages in it.
    hold_stages = set()
    for name in (n.lower() for n in as_list(settings["hold_stages"])):
        if name in STAGES:
            hold_stages.add(name)
        elif name in SLICE_CELLS:
            hold_stages.update(SLICE_CELLS[name])
        else:
            warnings.append(f"campaign.md: hold_stages has '{name}', which is not a stage or slice "
                            f"({', '.join(STAGES)}, post-deploy); it holds nothing.")
    paused = flag(settings, "paused", ("yes", "true", "y", "on"), warnings)
    per_run_match = re.match(r"\s*(\d+)", settings["items_per_run"])
    per_run = int(per_run_match.group(1)) if per_run_match else 10 ** 6
    max_open = int(number(settings, "max_open_prs"))
    run_at_once = max(1, int(number(settings, "max_parallel_agents")))
    expires = timedelta(hours=number(settings, "claim_expires_hours"))
    claim_name = settings["claim_name"].strip().lower() or DEFAULTS["claim_name"]
    if not pilot_done and not pilot_apps:
        warnings.append("campaign.md: pilot_apps is blank and pilot_done is not yes, so no app can be picked. "
                        "Name the pilot apps, or set pilot_done once the pilot is reviewed.")

    apps, notes, claims, unrecognised = {}, {}, {}, []
    for app, row in rows.items():
        apps[app] = {}
        for stage in STAGES:
            cell = row.get(colmap.get(stage, ""), "")
            state = state_of(cell)
            if state is None:
                unrecognised.append({"app": app, "stage": stage, "cell": cell})
                state = UNRECOGNISED  # do not act on a cell nobody can read
            apps[app][stage] = state
        notes[app] = row.get("notes", "")
        claim = (row.get("claimed by") or row.get("claim") or "").strip().strip("-").strip()
        if claim:
            claims[app] = claim
    withheld = sorted({u["app"] for u in unrecognised})
    if unrecognised:
        shown = "; ".join(f"{u['app']} {u['stage']}: '{u['cell']}'" for u in unrecognised[:8])
        warnings.append(f"{len(unrecognised)} unrecognised cell(s) in matrix.md ({shown}"
                        f"{'; ...' if len(unrecognised) > 8 else ''}). Apps with one are withheld from `next` until the "
                        f"cell holds one of: {', '.join(WORDS)}, or is blank.")

    # Work in a column no slice in `order` covers is never handed out: say so.
    for stage in STAGES:
        if stage in hold_stages or stage not in colmap:
            continue
        covering = [name for name, cells in SLICE_CELLS.items() if stage in cells]
        missing = sum(1 for cells in apps.values() if cells[stage] == "MISSING")
        wiring = sum(1 for cells in apps.values() if cells[stage] == "WIRING")
        if missing and not any(name in order for name in covering):
            warnings.append(f"{missing} MISSING cell(s) in the '{stage}' column will never be handed out: `order` has no "
                            f"slice that covers it. Add '{covering[0]}' to order (in campaign.md and on the tracker page).")
        if wiring and "wiring" not in order:
            warnings.append(f"{wiring} WIRING cell(s) in the '{stage}' column will never be handed out: add 'wiring' to order.")

    open_prs = sorted(app for app, cells in apps.items() if "PR" in cells.values())
    taken = sorted(app for app, cells in apps.items() if "TAKEN" in cells.values())

    now = datetime.now(timezone.utc)
    stale_claims, stale_own = [], set()
    for app, claim in sorted(claims.items()):
        when = CLAIM_TIME.search(claim)
        if not when:
            stale_claims.append({"app": app, "claimed_by": claim, "problem": "no date and time in the claim"})
            continue
        claimed_at = datetime.strptime(" ".join(when.groups()), "%Y-%m-%d %H:%M").replace(tzinfo=timezone.utc)
        if now - claimed_at > expires:
            own = clean_text(claim).lower().startswith(claim_name)
            stale_claims.append({"app": app, "claimed_by": claim,
                                 "problem": f"older than {settings['claim_expires_hours']} hours",
                                 "own": own})
            if own and app not in open_prs and app not in taken and app not in skip_apps:
                stale_own.add(app)
    # A claim left by this campaign's own dead run is picked up again, not counted as work in progress.
    in_progress = set(open_prs) | (set(claims) - stale_own)
    slots = max(0, max_open - len(in_progress))

    def first_slice(cells):
        for name in order:
            if name == "wiring":
                stages = [s for s in STAGES if cells[s] == "WIRING" and s not in hold_stages]
            else:
                stages = [s for s in SLICE_CELLS[name] if cells[s] == "MISSING" and s not in hold_stages]
            if stages:
                return name, stages
        return None, []

    def whole_app(cells):
        """Wiring first if there is any; otherwise everything missing, in the campaign's order."""
        wiring = [s for s in STAGES if cells[s] == "WIRING" and s not in hold_stages]
        if wiring and "wiring" in order:
            return "wiring", wiring
        stages = [s for name in order if name != "wiring" for s in SLICE_CELLS[name]
                  if cells[s] == "MISSING" and s not in hold_stages]
        return ("app", stages) if stages else (None, [])

    pick = whole_app if work_unit == "app" else first_slice
    candidates, held_for_pilot = [], []
    for app, cells in apps.items():
        if app in in_progress or app in stale_own or app in skip_apps or app in taken or app in withheld:
            continue
        name, stages = pick(cells)
        if name is None:
            continue
        if not pilot_done and app not in pilot_apps:
            held_for_pilot.append(app)
            continue
        remaining = sum(1 for s in STAGES if cells[s] in OPEN)
        if name in order:
            rank = order.index(name)
        else:
            # A whole-app item ranks by the first kind of work it contains, so an app that still has
            # credit to earn comes before one with only its migration left.
            first = next((s for s in order if s != "wiring" and stages[0] in SLICE_CELLS[s]), None)
            rank = order.index(first) if first else len(order)
        candidates.append((rank, remaining, app, name, stages))
    candidates.sort()

    resume = []
    for app in sorted(stale_own):
        name, stages = pick(apps[app])
        resume.append({"app": app, "claimed_by": claims[app], "slice": name, "stages": stages,
                       "note": "the campaign's own claim from a run that did not finish: continue from the app's branch and notes"
                               if stages else "stale own claim and nothing left to start: check the branch and PR, then clear the claim"})

    counts = {}
    for cells in apps.values():
        for stage in STAGES:
            label = cells[stage] or "(not in the campaign)"
            if stage == "migration" and cells[stage]:
                label = "migration " + cells[stage]
            counts[label] = counts.get(label, 0) + 1

    result = {
        "paused": paused,
        "work_unit": work_unit,
        "run_at_once": run_at_once,
        "pr_per": pr_per,
        "own_app_changes": own_app_changes,
        "why_nothing_to_start": ("paused" if paused else
                                 "everything the pilot apps can do is done or waiting; a person reviews the pilot and sets pilot_done"
                                 if not candidates and held_for_pilot and not pilot_done else
                                 "no open-PR slots left" if candidates and slots == 0 else
                                 "nothing left to hand out" if not candidates else ""),
        "items_per_run": settings["items_per_run"] or "no limit",
        "next": [] if paused else [{"app": app, "slice": name, "stages": stages}
                                   for _, _, app, name, stages in candidates[:min(slots, per_run)]],
        "resume": [] if paused else resume,
        "slots": slots,
        "open_prs": open_prs,
        "claimed": [{"app": app, "claimed_by": claim} for app, claim in sorted(claims.items())],
        "stale_claims": stale_claims,
        "taken_outside_campaign": [{"app": app, "stages": [s for s in STAGES if apps[app][s] == "TAKEN"],
                                    "notes": notes.get(app, "")} for app in taken],
        "not_started_for_lack_of_slots": [app for _, _, app, _, _ in candidates[slots:]],
        "merged_waiting_for_the_dashboard": [{"app": app, "stages": [s for s in STAGES if cells[s] == "MERGED"]}
                                             for app, cells in sorted(apps.items()) if "MERGED" in cells.values()],
        "held_until_pilot_done": sorted(held_for_pilot),
        "held_stages_not_ready": [{"app": app, "stages": [s for s in STAGES if s in hold_stages and cells[s] in ("MISSING", "WIRING")]}
                                  for app, cells in sorted(apps.items())
                                  if any(s in hold_stages and cells[s] in ("MISSING", "WIRING") for s in STAGES)],
        "pilot_done": pilot_done,
        "waiting_on_people": [
            {"app": app, "stage": stage, "state": cells[stage], "notes": notes.get(app, "")}
            for app, cells in sorted(apps.items()) for stage in STAGES if cells[stage] in ("BLOCKED", "N/A?")
        ],
        "finished_apps": sorted(app for app, cells in apps.items()
                                if "DONE" in cells.values() and not any(c in OPEN or c == UNRECOGNISED for c in cells.values())),
        "counts": counts,
        "unrecognised": unrecognised,
        "withheld_for_unrecognised_cells": withheld,
        "apps": len(apps),
    }
    if pilot_apps and not pilot_done:
        missing = [a for a in pilot_apps if a not in apps]
        if missing:
            warnings.append(f"pilot_apps not found in matrix.md: {missing}")

    # Compare with the dashboard, where a snapshot is at hand. The dashboard never changes the
    # campaign by itself: these lists are for the agent to check and for people to decide on.
    dashboard_path = folder / "dashboard.md"
    if dashboard_path.exists():
        done_words = {w.casefold() for w in as_list(settings["dashboard_done"])}
        exempt_words = {w.casefold() for w in as_list(settings["dashboard_exempt"])}
        board, board_columns = read_table(dashboard_path)
        board_map = stage_columns(board_columns)
        confirm, gaps, beyond, disagree, board_counts = [], [], [], [], {}
        for app, row in board.items():
            for stage in STAGES:
                official = clean_text(row.get(board_map.get(stage, ""), ""))
                if not official:
                    continue
                board_counts[official] = board_counts.get(official, 0) + 1
                met = official.casefold() in done_words
                exempt = official.casefold() in exempt_words
                ours = apps.get(app, {}).get(stage, "")
                entry = {"app": app, "stage": stage, "dashboard_says": official, "campaign_says": ours}
                if met and ours in ("PR", "MERGED", "MISSING", "WIRING", "BLOCKED"):
                    confirm.append(entry)
                elif exempt and ours in OPEN:
                    beyond.append(entry)
                elif not met and not exempt and ours == "":
                    gaps.append(entry)
                elif not met and not exempt and ours == "DONE":
                    disagree.append(entry)
        result.update({
            "confirm_done": confirm,
            "gaps_not_in_campaign": gaps,
            "beyond_credit": beyond,
            "done_but_dashboard_disagrees": disagree,
            "dashboard_counts": board_counts,
        })
        if not done_words:
            warnings.append("campaign.md dashboard_done is empty, so the dashboard comparison cannot tell which "
                            "statuses mean credit is earned.")

    if warnings:
        result["warnings"] = warnings
        result["warning"] = " ".join(warnings)  # the older single-string form
        for line in warnings:
            print("WARNING: " + line, file=sys.stderr)
    json.dump(result, sys.stdout, indent=2)
    sys.stdout.write("\n")


if __name__ == "__main__":
    main()
