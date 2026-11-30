# Test-credit campaign

The rollout across every app, run as one tracked piece of work. This file and `matrix.md` are the
campaign's whole state: any session can pick it up from them.

## Settings

`scripts/next_items.py` reads the settings below. Edit the values, keep the names.

max_open_prs: 5
pilot_apps:
pilot_done: no
order: wiring, unit, component, post-deploy, contract, migration
skip_apps:
claim_expires_hours: 24
claim_name: test-credit-agent
paused: no
work_unit: app
max_parallel_agents: 2
pr_per: stage
own_app_changes: trigger
hold_stages:
items_per_run:
dashboard_done:
dashboard_exempt:
tracker:

- `max_open_prs`: how many apps may have an open pull request at once. Set it to what the reviewers can keep up with.
- `pilot_apps`: three apps that differ from each other, comma-separated. Only these are worked on until the pilot is done.
- `pilot_done`: a person changes this to `yes` once the pilot's pull requests have been reviewed and the lessons folded back. The agent never changes it.
- `order`: which kind of work comes first. `wiring` is cheapest: tests exist and only the upload is missing. `migration` is moving an app's tests out of the shared automation repo, and is last so it never holds up credit.
- `skip_apps`: apps to leave alone for now, comma-separated.
- `claim_expires_hours`: how old a check-out can be before it is reported as stale.
- `claim_name`: the name this campaign writes at the start of every claim it makes in `Claimed by`, followed by the date and time in UTC, for example `test-credit-agent 2026-01-15T14:05Z`. A claim that starts with this name and has gone stale is the campaign's own, left by a run that died: the picker lists it under `resume` instead of counting it as work in progress. Anyone else's claim is never resumed.
- `paused`: `yes` stops the agent starting anything new. Follow-up on open pull requests still happens.
- `work_unit`: `app` means one agent walks through everything an app is missing and opens one pull request. `slice` means each kind of test is its own work item and pull request.
- `max_parallel_agents`: how many agents work at the same time.
- `pr_per`: `stage` means each kind of test gets its own small pull request, each built on the one before. `app` means one pull request for the whole app.
- `own_app_changes`: what the agent may add to an app's own production code when a test needs it. `propose`: nothing, it only proposes. `read-only`: an operation that reports on something the app produced. `trigger`: also an operation that sets off the app's own work, for an app with no other way in over HTTP. `all`: also an operation that creates data. It never changes another team's service. Start from the value in `orientation.md`.
- `hold_stages`: stages the campaign does not hand out yet, comma-separated, because nobody yet knows how they are reported for credit. For example `contract, acceptance, e2e`. Remove a stage once the contract says how it earns credit.
- `items_per_run`: how many items one run may finish before it stops, for example `2`. Blank means it carries on until the picker has nothing to start.
- `dashboard_done`: the official dashboard statuses that mean credit is earned, exactly as the dashboard writes them, comma-separated. Copy them from the contract. They are used only to compare the campaign with the dashboard snapshot.
- `dashboard_exempt`: the official statuses that mean a stage is descoped or exempt, the same way.
- `tracker`: where the shared copy of the matrix lives, if there is one, for example a Confluence page address. Blank means the files in this folder are the only copy.

## Waiting on people

Things only a person can do. Oldest first. Remove a line when it is done.

| What is needed | From whom | Since | For which app and stage |
|---|---|---|---|

## Log

One line per work item, newest last.

| Date | App | Slice | Result | Hand-offs raised | Learned |
|---|---|---|---|---|---|

## Lessons to fold back

Corrections to the contract or the harness that came out of reviews, each with whether it has been applied.

-
