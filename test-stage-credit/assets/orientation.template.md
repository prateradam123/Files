# Orientation

What the skill has learned about this environment, and where each fact came from. Facts about earning credit go in `credit-contract.md`; this file records the tools, sources, people and limits around them.

Fill in only what the request in hand needs, and leave the rest blank until a later request needs it. A Check of one app needs sections 0, 1, 5 and 9. A Fix of one app also needs sections 2 and 3, any open questions in 8, and the contract fields for that stage and deploy path. A campaign needs all of it.

- Started on:

Confirmations. Nothing is changed in any repo until the first row exists.

| Date | Confirmed by | What it covered |
|---|---|---|
| | | |

## 0. The team's names

The skill uses plain names; this is what this team calls each one. Use these names with the user, in pull requests and on the tracker page.

| In this skill | What this team calls it | Where that came from |
|---|---|---|
| The dashboard (where test-stage credit shows) | | |
| The testing standard | | |
| The results service (where results are uploaded under a test type) | | |
| Its upload step, exactly as a credited Jenkinsfile writes it | | |
| The status tool | | |
| Other words the user uses for this work | | |

- Added to the `description` line of this skill's `SKILL.md` (date, who agreed), or not:

## 1. Tools

| For | Skill, connector or command to use | Checked with | Works? | If not, the fallback |
|---|---|---|---|---|
| dashboard status `(required)` | | | | |
| Bitbucket: repos, branches, pull requests `(required)` | | | | |
| Confluence: reading docs, writing the tracker page | | | | |
| Searching internal docs | | | | |
| Jenkins: job definitions and build logs | | | | |
| Spinnaker: pipeline definitions | | | | |
| PactFlow | | | | |
| Tickets, if a pull request needs one | | | | |
| Other | | | | |

## 2. Building and running tests here

- A representative app built with its normal command (app, command, result):
- Internal package repository (name, reachable or not, how credentials are supplied):
- Java and build tool versions the apps need, and what is installed here:
- Test environments reachable from here (normally none; after-deploy tests then run only in the pipeline):

## 3. What the agent may do

- Push branches and open pull requests:
- Edit pipeline definitions (the Jenkinsfile in a repo; Spinnaker):
- Write to the tracker page:
- Add to an app's own production code when a test needs it (`own_app_changes`): `propose` (nothing, only propose), `read-only` (a report operation), `trigger` (also a trigger operation for an app with no other way in; the default), or `all` (also an operation that creates data):
- Anything it must never touch:

## 4. Sources read

| Source (title and link) | Read on | What was taken from it | Written to |
|---|---|---|---|
| | | | |

## 5. Example repos read

| Kind | Repo | What it showed |
|---|---|---|
| Shows credit, deployed by Spinnaker | | |
| Shows credit, deployed by Jenkins | | |
| Typical app without credit | | |
| Infrastructure or non-code repo | | |
| Existing automation tests (one row for each repo) | | |

## 6. People

| For | Who |
|---|---|
| The testing standard, and exemptions | |
| The results service | |
| The shared Jenkins library | |
| The Spinnaker pipelines (who can read or export them, and add a test stage) | |
| PactFlow | |
| Reviewing the pull requests | |

## 7. Where documents and real repos disagree

-

## 8. Open questions

| Question | Best guess | Who can answer | What it blocks |
|---|---|---|---|
| | | | |

## 9. Ready for

| Work | Ready? (yes, no, or "tests yes, reporting no") | Waiting on |
|---|---|---|
| Check, on one app or many (read-only) | | |
| Fix on apps deployed by Spinnaker: unit, component | | |
| Fix on apps deployed by Spinnaker: contract | | |
| Fix on apps deployed by Spinnaker: acceptance, e2e | | |
| Fix on apps deployed by Jenkins: unit, component | | |
| Fix on apps deployed by Jenkins: contract | | |
| Fix on apps deployed by Jenkins: acceptance, e2e | | |
| A campaign across many apps | | |
| A campaign with the shared tracker | | |

## 10. Suggestions for the skill itself

Things learned here that should change the skill's own files. A person decides; the skill does not rewrite itself.

-
