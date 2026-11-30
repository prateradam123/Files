# Campaign: the same work across many apps

## Contents

- When to use this
- The order
- Audit: where every app stands
- Plan: decide what the campaign will do
- Setting up
- Every run
- The pilot, and locking the pattern
- Work the dashboard does not ask for
- The status report
- A shared tracker
- Working on an app the campaign covers
- Running it unattended

## When to use this

Only when the user asks for a rollout across many apps. One app, or a handful of named apps, is Check and Fix in SKILL.md, with none of what is below.

A campaign is that same Check and Fix run as one tracked, resumable piece of work. Its whole state is two files in the working folder: `matrix.md`, where every app and stage stands, and `campaign.md`, the campaign's settings and log. Any session can pick it up from those; nothing depends on what an earlier session remembers.

A campaign needs the whole of orientation, for every deploy path in scope, not the part one app needed. Finish it first.

## The order

Orient in full, Audit, Plan, then the campaign itself: a pilot on three varied apps, locking the pattern, and then the rest. The pilot comes before the rest because the first few apps always expose wrong assumptions, and it is far cheaper to find them in 3 PRs than in 30.

## Audit: where every app stands

This is Check from SKILL.md, run across every repo in scope.

1. Write the dashboard snapshot. Get each repo's per-stage status from the status tool and write it to `dashboard.md`, in the dashboard's own words, exactly as given. Only repos that `apps.md` puts in the campaign go further; an infrastructure or non-code repo, or one the dashboard has descoped entirely, needs nothing more.
2. For every stage the dashboard shows as neither met nor descoped, clone or pull the repo and check for work already in flight: `python3 scripts/find_inflight.py <repo>` lists unmerged branches that touch a test stage, and Bitbucket shows which have an open PR.
3. Run `python3 scripts/scan_repo.py <repo>` (the path is relative to this skill; it accepts many repos at once). It prints JSON with the tests found for each stage, the frameworks in the build, the app's contract role, and each Jenkinsfile's stages and upload lines. Pass `--upload-pattern` with the upload step's name from contract §3, and `--type-strings` with the values from contract §2 as one comma-separated list, so it reports which ones each pipeline mentions. Without `--upload-pattern` it guesses (any step whose name contains upload or publish) and says so in its output.
4. Classify each of those stages using `references/audit.md`: tests exist but are not reported, no tests, or already in flight. The scan works from text patterns, so open the example files it lists before trusting a surprising result.
5. For each repo of existing automation tests that contract §6 names, index it: `python3 scripts/index_automation.py <automation-repo> --apps <names>` lists the existing scenarios and tests that appear to be about each app. The team means the tests in each app's repo to replace the shared repo's, so this list is also the checklist for moving that app out. `references/existing-automation.md` has the whole procedure.
6. Write what was found for each app, with one line of evidence per stage looked at and the existing scenarios found for it, into its notes file `apps/<app>.md`.

The scan is deterministic and takes seconds, so re-run it whenever the audit is refreshed. Use subagents only for the stages that need a closer read.

## Plan: decide what the campaign will do

The dashboard is an input. What the team tracks is its own campaign: what it decided to do about the dashboard, and where each piece stands.

1. Draft the campaign matrix in `matrix.md` from the audit. For each app with something to do, put `MISSING`, `WIRING` or `TAKEN` in each stage the dashboard shows as not met. Leave blank what is met or descoped. Put `TODO` in the `migration` column for each app that has tests in the shared automation repo. Leave out repos with nothing to do.
2. Show the user the draft with its counts, and ask what they want changed. They add anything they want that the dashboard does not require, such as a descoped stage they still want covered, and take out anything they do not want done now.
3. The agreed matrix is the campaign. From here on its scope belongs to people: the agent moves a cell from one state to the next as work progresses, and never adds a stage or takes one out. See "Who decides what is in the campaign" in `references/audit.md`.

4. Stages nobody yet knows how to report, because no app shows that credit and no person has confirmed how it is earned, go in `hold_stages` in `campaign.md`. The picker then leaves them out of the work it hands out and lists them under `held_stages_not_ready`. Take a stage off the list once the contract says how it is reported. Tests for a held stage can still be written if the user asks; by default the campaign spends its time where credit can land.

Finish with the counts and the order the campaign will work in.

If the user asked only for a plan, stop here. Write `matrix.md` and `campaign.md` marked as drafts, propose the pilot apps and the settings, and change nothing in any repo. The campaign starts when the user agrees the matrix and the pilots.

## Setting up

1. Copy `assets/campaign.template.md` to `campaign.md` in the working folder.
2. With the user, choose three pilot apps, from those in scope, that differ from each other (type, build tool, how much they already have, how many neighbours). Include at least one app for each deploy path, so the Jenkins path gets piloted as well as the Spinnaker one; and set how many apps may have an open PR at once. That number is what the reviewers can keep up with, not what the agent can produce.

## Every run

Three things hold whether or not there is a shared tracker:

- Claim before working. Write the claim into the app's `Claimed by` cell in `matrix.md`, and clear it when the PR is open. With a shared tracker the same step is done on the page, as described below.
- Check `hold_stages` against the contract at the start of every run. A stage whose reporting nobody can yet describe belongs on it; a stage the contract now covers comes off. Outside a campaign, tests for such a stage are still written when asked for; a campaign holds them by default so its time goes where credit can land.
- `campaign.md` and `matrix.md` are the campaign's settings and scope. Where they differ from something written earlier in `orientation.md`, such as a first proposal for the pilot, they win.

1. Follow up before starting anything new. For each cell in `PR`: has it merged, and has its pipeline run? Run Verify. Credit showing means `DONE`. Merged with a failing stage or no credit means fix it now; a broken pipeline on the main branch costs more than a late start on the next app.
2. Ask what is next: `python3 scripts/next_items.py <working folder>`. Read its `warnings` and `unrecognised` lists first: an app with a cell that is not a campaign word is withheld until a person fixes the cell. Apps under `resume` are the campaign's own unfinished work; continue them from their branch and notes, and they use no slot. It reads both files and prints the work items to start, in order. It applies the rules, so do not pick by hand: the order in `campaign.md`, pilot apps only until the pilot is done, never more than the allowed number of apps with an open PR, and no new work for an app that already has one.
3. Run each item as Fix (in SKILL.md), in a fresh subagent with its own checkout (where the session cannot start subagents, work the items yourself, one at a time), given the contract, the app's matrix row, evidence and notes file, this skill, the item's stages, and the `own_app_changes` setting. Run at most `max_parallel_agents` of them at the same time (the script prints it as `run_at_once`), which is two unless the settings say otherwise; the team's experience is that more at once works poorly. Start the next as each one finishes.
4. As each one finishes, update the matrix, add a line to the log in `campaign.md`, and add anything only a person can do to its "Waiting on people" table.
5. Do not start new apps while the oldest open PR has waited more than a week for review; say so in the status report and name the reviewer. Stop when the script returns nothing to start, or when `items_per_run` items are finished, or when the user set a limit for this run. Do not open more PRs than the limit to look busy: unreviewed PRs are not progress.

A work item is one app, except that a `wiring` item is only the reporting: the app comes back as an item of its own for whatever else it is missing. A cell with a PR that has no address yet is written `PR` followed by where its description is.

A work item is one app. One subagent walks through everything that app is missing, in order, in a single session, so what it learns about the app while writing one kind of test carries into the next. It opens a small PR for each kind of test, each built on the one before (see "Pull requests" under Fix in SKILL.md).

Where an app's tests exist and only the upload is missing, `wiring` is a work item of its own, done before anything else, because it earns credit the same day and needs little review. The pilot gate still comes first: until the pilot is done, only pilot apps are worked on, wiring included. A wrong upload copied to every app is exactly what the pilot is there to catch, so make one of the pilot apps a wiring-only one if there is one.

If a single session cannot finish an app, it commits what is done, records where it stopped in the app's notes file, and leaves its claim in place. The next run continues from the branch and the notes.

Setting `work_unit` to `slice` makes each kind of test its own work item and PR, in this order: `wiring`, `unit`, `component`, `post-deploy` (acceptance and e2e together, since they share a module), `contract`, `migration`. Use it only if reviewers ask for smaller PRs; it costs each agent the context the previous one built up.

## The pilot, and locking the pattern

The pilot gate: until `campaign.md` says `pilot_done: yes`, only the pilot apps are worked on. The pilot is finished when every stage the pilot apps can do now, leaving out the stages on `hold_stages`, is merged and shows credit. The picker says so under `why_nothing_to_start` when that is why it hands out nothing. When their PRs have been reviewed, lock the pattern as described below, write the corrections under "Lessons to fold back", and ask the user to set `pilot_done: yes`. A person makes that change. The agent never does.

### After the pilot: lock the pattern

Nothing shared is built for this work; that rule is in SKILL.md, under Fix. Consistency comes from copying one pattern, not from sharing code:

- After the pilot apps merge and show credit, record the pattern that worked in contract §6: the exact build snippet, the Jenkinsfile stages, and the names and locations of the test support classes. Name one pilot app as the copy source.
- Every later Fix copies that pattern unchanged, adapting only what the app requires. A reviewer who has seen one PR has then seen the shape of all of them.
- If the pilot shows a harness file needs the same change in every app, tell the user which file under `assets/harness/` to change and how, so the skill's copy is corrected once and later apps get the corrected version. Do not let each app drift its own way.
- If the pattern has to change later (the results service or the standard changes), update contract §6 and re-run Fix across the apps. The scan's pipeline output shows which repos still carry the old one.

## Work the dashboard does not ask for

The campaign can include work the dashboard does not require, such as an e2e stage it has descoped that the team still wants. A person asks for it by writing `MISSING` in that cell of the campaign matrix; the agent never adds it. It is done like any other work, and reported as its own count so credit work and extra work are not mixed.

## The status report

End every run with the campaign status:

- how many cells are in each state, and which apps are finished;
- how many credited stages are thin (`smoke only`, refusals only, or `hollow`), and which;
- work beyond credit, as its own count: how much the campaign includes, and how much is done;
- anything the dashboard shows as not met that the campaign leaves out, for a person to decide on;
- how many apps are marked `needs infra reach`, and for which kinds of resource;
- the migration out of the shared automation repo: apps moved out, apps still to go, how many tests are staying there as cross-app flows, and how many still need a home (browser tests, unplaced tests);
- open PRs, oldest first;
- what is waiting on people, grouped by who, oldest first;
- decisions needed, each with a recommendation;
- what the next run will start.

## A shared tracker

The matrix can live on a shared page, such as a Confluence page, so everyone sees the same thing, people can steer the campaign without touching files, and nobody works on an app someone else has taken. `campaign.md` records where under `tracker`. Lay the page out from `assets/tracker-page.template.md`: a summary, what needs a person, a controls table, and the matrix with a `Claimed by` column. Each app also gets a child page under the tracker holding its notes file, linked from its row, so the detail about an app is one click from its status. Logs and the contract stay in the working folder.

Three things make this work, and the steps below depend on them:

- One automated writer. Only the session running the campaign reads and writes the page. The subagents doing Fix never touch it; they report back and the campaign session records the result. A shared page has no real locks, and one writer avoids nearly every collision.
- People steer from the page. The Controls table holds the campaign's settings. People change them there (pause, the limit, the pilot gate, apps to skip) and the agent only reads them.
- The dashboard stays the judge of credit, and the page stays the team's plan. The page is not a copy of the dashboard. Every run compares the two, so a cell is only called done when the dashboard agrees, and anything the dashboard shows that the plan does not cover gets raised.

When a tracker is set, the page is the master copy and the working folder holds copies of it:

1. Pull. Read the page. Rewrite `matrix.md` from its Matrix table, cell for cell, including `Claimed by`: save the page's text to a file and run `python3 scripts/matrix_from_page.py <saved page> <working folder>`, which also prints the page's Controls to compare with `campaign.md`. It keeps the old file as `matrix.md.bak`, refuses to write if any stage cell is not a campaign word, and fails if the page has two matrix tables. Where the page and `campaign.md` differ on a setting, the page wins, with one exception: anyone can edit a page, so the page may lower `own_app_changes` but never raise it above what the user confirmed in `orientation.md`. A raise waits until the user confirms it in the conversation. Copy the Controls values into the settings lines of `campaign.md`. For each app about to be worked on, copy its child page into `apps/<app>.md`. People may have changed either since the last run.
2. Compare with the dashboard. Rewrite `dashboard.md` from the status tool, then read the comparison lists `scripts/next_items.py` prints. Mark a cell `DONE` once the dashboard confirms it. Report stages the dashboard shows as not met that the campaign leaves out, above all one that has lost credit. Do not add or remove campaign cells; people decide the scope.
3. Pick. Run `scripts/next_items.py`. It treats a claimed app as taken, counting toward the limit, and picks nothing when `paused` is `yes`.
4. Check out. Before starting an item, write your claim into that app's `Claimed by` cell: the campaign's `claim_name` (default `test-credit-agent`) and the date and time in UTC, for example `test-credit-agent 2026-01-15T14:05Z`. Read the page again, and also check that no branch for the item already exists, since a page edit is not a lock. If the cell holds your claim, the item is yours. If it holds someone else's, they got there first: drop the item and pick again.
5. Work, then check in. When the PR is open, set the app's cells to `PR` with the link and clear the claim. If the work is abandoned, clear the claim and say why in Notes.
6. Publish notes. Copy each app's notes file that changed in this run to its child page, replacing what was there, and rewrite `matrix.md` from the page once the last write is in, so the file and the page end the run the same. Subagents hand their notes back with their result; only the campaign session writes pages.
7. Close the run. Add anything only a person can do to "Needs a person", remove rows people have ticked as done after confirming they are, rewrite the Summary and the "Last updated" line, and save with a version comment that says what this run did.

Rules for writing to the page:

- Read it immediately before every write, and change only what is yours: the stage cells, your own claims, the Summary, and new rows in "Needs a person". Never change the Controls, a person's claim, or their notes.
- Keep the status words exactly as the template gives them. No colours, emoji or status macros in the stage cells: the script reads them as text.
- If a save is refused because the page changed since it was read, read it again, apply only your own changes to the new version, and save again.
- Stale claims: the script lists claims older than `claim_expires_hours`, and claims with no date. The campaign's own stale claims are listed under `resume`: continue from the branch and the notes, as for a session that died. For anyone else's, ask the user; never take over a person's claim.
- If the page cannot be reached, say so and stop before starting new work. Carrying on from the local copy risks doing something already claimed.

Use whatever access to the tracker this session has, such as a Confluence connector. Record in `campaign.md` how it was reached, so the next session does the same.

## Working on an app the campaign covers

Someone may ask for a one-off Check or Fix on an app while a campaign is running. A Check changes nothing and needs no care. Before a Fix:

1. If `campaign.md` names a tracker, pull the page first, as in the steps above.
2. Look at the app's row. If it has a claim, or a cell in `PR` or `TAKEN`, stop and tell the user who has it. Do not work around it.
3. Otherwise check the app out as the campaign does: write a claim into its `Claimed by` cell before starting, on the tracker page or in `matrix.md` when there is no page. Do the work, and check it in: cells to `PR` with their links, the claim cleared, the notes published.
4. A one-off the user asked for by name goes ahead even if the pilot is not finished and the app is not a pilot app; the user's request is the decision. Say so in the log. Its PR still counts toward `max_open_prs`.
5. If the app has no row in the matrix, leave the matrix alone and tell the user the work is outside the campaign. People decide what the campaign covers.

## Running it unattended

 once the pilot gate is passed, the campaign can be run on a schedule, for example once each working day, with the instruction "continue the test-credit campaign". Each run is bounded by the open-PR limit, so nothing piles up while nobody is reviewing. If two runs in a row start nothing, say so plainly: the campaign is waiting on people, and running it again will not help.
