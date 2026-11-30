# Moving out of the shared automation repo

## Contents

- The aim
- Indexing the shared repo
- Credit first, then the rest
- A decision for every existing test
- Choosing the first few
- Bringing a scenario across
- What the old tests tell you about test data
- The ledger
- Taking tests out of the shared repo
- What stays in the shared repo
- What still needs a home

Three things that come up when bringing scenarios across:

- Index with every app name the team knows at once, including apps outside this piece of work, not one app at a time (`--apps a,b,c`). The indexer can only notice a second app if it was given that app's name. Only then can a scenario that crosses apps be told from one that belongs to a single app.
- Keep a scenario's wording, except where it carries an environment's identifiers, such as a named test customer. Word those by what they are ("the standard test customer") and read the identifier from the environment, as the data procedure says.
- A decision of "moved down to component" has nowhere to go when the request covers only acceptance and e2e. Record it in the ledger as "to move down: component (not done)", and put it in the app's notes as a scenario its component stage must include.

## The aim

The team wants to stop keeping every app's automation in one shared repo. It has grown heavy and hard to work in, with many teams changing it at once. The tests this campaign puts in each app's own repo are meant to replace the shared repo's tests for that app, not sit alongside them.

That makes this a migration. For each app, every existing test in the shared repo gets a decision, so that when the app is finished its tests can be removed from the shared repo without losing anything worth keeping.

The shared repo is not being deleted. Its future is to hold only the tests that cross several apps, the true end-to-end flows that belong to no single app. As each app's own tests move out, what is left in it is exactly that. The team has decided the direction and parked the rest: who owns that suite, when it runs, and how it is reorganised are not part of this campaign. Contract §6 records where the shared repo is, how its tests are run, and who may change it.

It is also a chance to tidy. Moving out is not copying everything across as it is: a test moves to the level where it belongs, repeats are merged, and what is out of date is dropped.

## Indexing the shared repo

Run once per audit, from a clone of the shared repo:

```
python3 scripts/index_automation.py <automation-repo> --apps <the in-campaign app names from apps.md, comma-separated>
```

It lists, for each app, the Cucumber scenarios and JUnit or TestNG test classes that appear to be about it, and for each scenario: its tags, its steps, how many actions it has, whether a tag marks it as switched off, whether it is a browser test, which other apps it mentions, any priority tags, and whether it repeats an earlier scenario's steps. It also lists the step-definition files with the request paths and settings each one uses.

- A match on the file's path or a tag is strong. A match only on the wording is weak, because a short app name is often an ordinary word ("orders"). Read weak matches before using them.
- Read the `unmatched` list too. A scenario about an app that never names it ends up there, and it still has to find a home before the shared repo can go.
- The list for an app is the checklist for its migration. Put `existing tests: N` in the app's Notes on the campaign matrix, and `TODO` in its `migration` column.

## Credit first, then the rest

Two pieces of work per app, in this order:

1. The tests that earn credit. Bring across the best few existing scenarios as the app's acceptance, e2e and component tests, as described under "Choosing the first few", and write new ones only where nothing existing covers a clear flow. This is the ordinary Fix work, and it comes first.
2. The migration. Work through everything else the index lists for the app until each has a decision, then ask for the app's tests to come out of the shared repo. This is the `migration` column on the campaign matrix. It is picked last by default, so it never holds up credit.

## A decision for every existing test

| The existing test | Decision |
|---|---|
| Calls only this app, through its API, and checks a clear flow | Move to acceptance (one action) or e2e (a journey) |
| Checks a detail: a validation rule, a field, an edge case | Move down, to a component scenario or a unit test, where it runs faster and can be thorough. Do not carry dozens of fine-grained checks into the post-deploy suite. |
| Tests a failure the real environment cannot produce on demand | Move to a component scenario, where a fake can produce it |
| Has the same steps as another with different values | Merge. Keep one scenario, with a short examples table where the values really are different cases. |
| Is for an operation that no longer exists or has changed shape | Retire. Check the paths its step code calls against the app's current endpoints before deciding. |
| Is switched off (`@wip`, `@ignore`, `@manual` and the like) | Ask the team once per app: finish it or retire it. Do not switch a test on to make up numbers, and do not drop one silently. |
| Is failing or flaky in the shared repo | Find out why before moving it. A broken test in an app's pipeline blocks that app's deploys. |
| Acts on, or checks, more than one app | Stays in the shared repo; see "What stays in the shared repo" |
| Drives a browser | See "What still needs a home" |

Nothing counts for both acceptance and e2e, and the scan's shape check still has to pass on what comes across.

## Choosing the first few

For the credit work, when several existing scenarios cover the same flow, take:

1. One the team marked as mattering most. The index lists `priority_tags` such as `@smoke` or `@critical`.
2. One that still matches the app's current endpoints.
3. One whose data can be set up from where the tests now run.
4. The plainest one, between two that are otherwise equal.

How many: one for each operation's main success case, a refusal only where callers rely on it, and one journey for each kind of thing the app manages. The rest are dealt with in the migration.

## Bringing a scenario across

- Keep the scenario's wording. It is the part the team already reviewed and recognises. Change it only where a step cannot be made true any more, and say so in the PR.
- Rewrite the step code on this skill's harness, inside the app's own repo. Do not copy the shared repo's framework, base classes or utilities across, and do not make the app's tests depend on the shared repo. The point of moving out is that each app stands alone.
- Say in the PR which scenarios came from the shared repo, with their file paths there, and which are new.
- Run them like any other scenario before the PR is opened, where the environment can be reached.

## What the old tests tell you about test data

The step code in the shared repo is the best available record of how test data really gets made. Before working through the data procedure in `stage-recipes.md` for an app, read the step files the index lists for its scenarios:

- which services' APIs the setup steps call, and with what payloads;
- which standing accounts, customers or products they rely on, and where those identifiers are kept;
- which settings they read for addresses and credentials.

Record what is reusable in the app's notes. A standing record the old tests use still has to be confirmed with its owners, but it is a far better starting point than asking for a new one.

## The ledger

Keep a table in the app's notes file with one line for every test the index listed for that app. It is what lets someone remove the app's tests from the shared repo with confidence.

```markdown
| Existing test | Was in | Decision | Now at | Why |
|---|---|---|---|---|
| A registered customer places an order | features/orders/place_order.feature | moved: acceptance | acceptance-tests/.../ordering.feature | |
| ...places an order for gadgets | features/orders/place_order.feature | merged | same scenario, examples table | same steps, different values |
| Order quantity must be a whole number | features/orders/validation.feature | moved down: component | features/component/ordering_rules.feature | a validation detail |
| A customer changes the delivery address | features/orders/place_order.feature | waiting | | switched off; asked the team |
| Legacy bulk import | features/orders/bulk.feature | retired | | the endpoint was removed |
| A web order is charged and confirmed | features/flows/order_to_cash.feature | stays | shared repo | acts on orders, billing and notifications |
```

The `migration` cell for an app is `DONE` when every line has a decision other than "waiting", everything marked moved is merged and has run green in the app's own pipeline, and the shared repo's owner has removed the app's moved and retired tests, or agreed in writing to remove them. Until then the cell says what it waits on. Lines marked `stays` do not hold it up.

## Taking tests out of the shared repo

Two copies of a test drift apart, so the originals should go once their replacements have proved themselves, not before.

- Wait until the app's own runs of the moved tests have been green for the number of runs contract §6 gives, or five if it gives none.
- Then prepare the removal: the exact files and scenarios to delete from the shared repo, taken from the ledger. Whether to open that as a PR against the shared repo or only list it for its owners is set in contract §6. Never push to the shared repo directly, and never remove another app's tests, a test marked `stays`, or shared step code that other apps or the cross-app flows still use.
- If the shared repo's runs count toward an app's credit on the dashboard today, say so before anything is removed: taking those scenarios out could take credit away until the app's own runs are being counted.
- Shared step files, utilities and settings stay until the last app that uses them has moved out. The index's `step_files` list shows what each is used for.

## What stays in the shared repo

Tests that cross several apps stay where they are. That is the shared repo's purpose from now on, so they need no new home and no new owner chosen by this campaign.

Telling a cross-app flow from an app's own test:

- If the scenario's actions and checks, its When and Then steps, are all on one app, and other apps appear only in the setup, it is that app's test. Move it, with the setup done through the other service's API in a Given step.
- If it acts on, or checks, more than one app, it is a cross-app flow. Mark it `stays` in the ledger of each app it touches, and leave it alone.

Do not rewrite, reorganise or re-tag the tests that stay; that is the parked work. Do not move a per-app test back into the shared repo, and do not add new per-app tests there. If the team later sets a rule for what may live in it, contract §6 will say.

A flow that stays does not earn any single app's e2e credit. Each app's e2e credit comes from the journeys in its own repo.

## What still needs a home

A few things fit neither an app's repo nor a suite of cross-app flows. Do not force them and do not drop them quietly. List each kind under "Needs a person" with a recommendation.

- Browser tests. The post-deploy tests in this skill call APIs. A browser test that covers one front-end belongs with that front-end and needs its own harness, which this skill does not provide. One that walks a whole journey across apps can stay with the cross-app flows.
- Tests for repos that are not in the campaign.
- Anything on the index's `unmatched` list that nobody can place.

Report in the campaign status how many tests are staying as cross-app flows, and how many of each kind above are still unplaced, so it is always clear how far the shared repo has slimmed down.
