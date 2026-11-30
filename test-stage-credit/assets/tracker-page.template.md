# Test-credit campaign tracker

Layout for the shared tracker page. Create the page with these four sections, in this order.

This page is the team's campaign: what we decided to do, and where each piece stands. It is not a copy of
the credit dashboard. (Link to the dashboard here.)

Last updated: (date and time, UTC) by (who). Next run: (when).

## Summary

The agent rewrites this at the end of every run.

| To do | PR open | Taken by someone else | Blocked | Waiting on a decision | Done | Apps finished |
|---|---|---|---|---|---|---|
| | | | | | | |

Of the work in this campaign, (number) stages go beyond what the dashboard requires; (number) of those are done.

Moving out of the shared automation repo: (number) apps moved out, (number) to go. Staying in the shared repo as cross-app flows: (number). Still needing a home: (number) browser tests, (number) unplaced.

On the dashboard but not in this campaign: (stages the dashboard shows as not met that we have left out, if any).

## Needs a person

The agent adds rows. People tick them off. Oldest first.

| What is needed | From whom | Since | App and stage | Done? |
|---|---|---|---|---|

## Controls

People edit these to steer the campaign. The agent reads them at the start of every run and never changes them.

| Setting | Value | Meaning |
|---|---|---|
| paused | no | `yes` stops the agent starting anything new |
| max_open_prs | 5 | How many apps may be in progress at once |
| pilot_apps | | Three apps that differ; only these are worked on until the pilot is done |
| pilot_done | no | Set to `yes` once the pilot's pull requests are reviewed and the lessons applied |
| order | wiring, unit, component, post-deploy, contract, migration | Which kind of work comes first. A kind of work left out of this list is never handed out. `migration` is moving an app's tests out of the shared automation repo, and is last so it never holds up credit |
| skip_apps | | Apps to leave alone for now |
| claim_expires_hours | 24 | How old a check-out can be before it is reported as stale |
| claim_name | test-credit-agent | The name the campaign's agent writes at the start of its claims. A stale claim that starts with it is the agent's own, from a run that died, and is picked up again; anyone else's is never taken over |
| work_unit | app | `app`: one agent walks through everything an app is missing, one pull request. `slice`: one kind of test at a time |
| max_parallel_agents | 2 | How many agents work at the same time |
| hold_stages | | Stages the campaign does not hand out yet because nobody knows how they are reported for credit, for example `contract, acceptance, e2e`. Take a stage off once that is known. |
| own_app_changes | trigger | What the agent may add to an app's own production code when a test needs it: `propose` (nothing), `read-only` (a status or lookup operation), `trigger` (also a way in over HTTP for an app that has none), `all` (also an operation that creates data) |
| pr_per | stage | `stage`: a small pull request per kind of test, each built on the one before. `app`: one pull request per app |
| items_per_run | | How many items one run may finish before it stops, for example `2`. Blank means it carries on until the picker has nothing to start |
| dashboard_done | | The dashboard's own statuses that mean credit is earned, exactly as the dashboard writes them, comma-separated. Used only to compare this page with the dashboard |
| dashboard_exempt | | The dashboard's own statuses that mean a stage is descoped or exempt, the same way |

## Matrix

One row per app that has something to do. The app's name links to its notes page, a child of this page, which
the agent keeps up to date.

A blank cell means that stage is not part of this campaign: it is already met on the dashboard, or descoped,
or we chose to leave it.

| App | Type | Deployed by | unit | component | contract | acceptance | e2e | migration | Claimed by | Notes |
|---|---|---|---|---|---|---|---|---|---|---|

`Type` is `service` or `lambda`. `Deployed by` is `Spinnaker` or `Jenkins`, and decides how that app's acceptance and e2e tests are run. Infrastructure, documentation and other repos that are not apps are not listed here.

`migration` tracks moving that app's existing tests out of the shared automation repo and into its own, with the same words as the other columns (`TODO` is read as `MISSING`). It is worked on after the columns that earn credit.

| In a cell | Meaning |
|---|---|
| `MISSING` | To do: no tests of this kind exist |
| `WIRING` | To do: tests exist, but nothing reports them to the dashboard |
| `PR <link>` | A pull request from this campaign is open |
| `MERGED` | The pull request is merged; waiting for the dashboard to show the credit |
| `TAKEN <branch or PR>` | Someone outside the campaign is already on it |
| `BLOCKED` | Cannot progress; the reason is in Notes |
| `N/A?` | Appears not to apply; waiting on a decision |
| `DONE` | Finished and confirmed |

Who changes what:

- People decide what is in the campaign. To add something, write `MISSING` in its cell, including for a stage
  the dashboard does not require. To drop something, clear the cell.
- The agent moves a cell from one state to the next as the work progresses. It never adds or removes work.
- A cell that holds none of these words is not acted on: the app is held back until a person fixes the cell. Bold, links and colour around a word are fine; extra words after it are fine; a different word is not.
- `Claimed by` is shared: the agent writes and clears its own claims, and a person taking an app by hand writes
  their name and the time there.
