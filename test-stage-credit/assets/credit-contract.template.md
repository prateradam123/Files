# Test-credit contract

Everything here is copied from a repo that shows credit or confirmed by a person. Nothing is guessed.
A field marked `(required)` must be filled in before the work that depends on it: a component Fix does not wait on the after-deploy fields. The rest help, and can be filled in as they are learned.

Some lines arrive already filled in, such as where after-deploy tests run from and the decisions in §7. They are what the team said when this skill was written, not something found in this environment. Confirm each during orientation, and correct any that have changed.

- Filled in on:
- Reference app(s), repo URL and commit:
- Confirmed by:

## 1. Reporting

- `(required)` Skill or command that pulls dashboard status:
- How to ask it for one app, and for all apps:
- `(required)` The dashboard's official statuses, exactly as it writes them:
  - those that mean credit is earned:
  - those that mean descoped or exempt:
  - all the others, and what each means:
- Time between an upload and the dashboard showing it:

## 2. Test types

`(required)` For each stage, where the dashboard takes credit from and what it must find there. Type strings are copied character for character.

| Stage | Credit source (results service or PactFlow) | Results-service test-type value, or what PactFlow must show | Where this came from |
|---|---|---|---|
| unit | | | |
| component | | | |
| contract | | | |
| acceptance | | | |
| e2e | | | |

"Where this came from" is a repo that shows credit for that stage (name it), a person (name them), or a document. A value known only from a document is unverified: say so in the cell, and do not judge or write reporting on it until a credited repo or the person who owns the answer confirms it. Where a credited repo and a document disagree, the repo wins; and once a document has been wrong about one value, treat its other values with more suspicion, not less.

- How the contract credit source was established (reporting output, a credited app's pipeline, or who confirmed it):

## 3. How results are reported for credit

The configuration that earns credit can differ by who deploys the app, and between tests that run in the build and tests that run after deploy. Fill in each cell that applies, from a credited reference repo on that path. Never assume one path's configuration works on the other.

| | Deployed by Spinnaker | Deployed by Jenkins |
|---|---|---|
| Credited reference repo for this path | | |
| `(required)` Tests in the build (unit, component, contract): how they are reported | | |
| `(required)` Tests after deploy (acceptance, e2e): how they are reported | | |
| What the reporting step takes as input (JUnit XML glob, Cucumber JSON, other) | | |
| Other values it needs (app identifier, version, environment) and where each comes from | | |
| Credentials it needs | | |
| Does it report when tests fail, or only on success | | |
| Test-type values, if they differ from §2 on this path | | |

"How they are reported" means the mechanism: a test type and results path set on a pipeline stage, a shared-library step, a plugin step, a CLI. Paste the exact stage or call for each filled cell here, labelled with its path and whether it is for the build or after deploy:

```
(paste here)
```

## 4. Credit bar

- `(required)` What earns credit (any upload, a passing upload, a minimum test count, a pass rate, coverage, a run within N days, a run on every release). Say so if it differs by deploy path:
- Where this is written down, or who confirmed it:

## 5. Pipeline shape

How after-deploy tests run depends on who deploys the app, so every fact about them is recorded once per deploy path. Fill in a column for each path the campaign has, from a reference repo deployed that way.

| | Deployed by Spinnaker | Deployed by Jenkins |
|---|---|---|
| Which repos (from `apps.md`) | Services on ECS | Lambdas |
| Reference repo for this path | | |
| `(required)` Where the acceptance and e2e stages are defined | A test stage in the Spinnaker pipeline | A stage in the Jenkinsfile, after the deploy |
| `(required)` How such a stage is defined, pasted from the reference | | |
| `(required)` Where the tests run from | A separate AWS account | |
| `(required)` What they can reach from there | HTTP APIs only | |
| `(required)` How addresses and tokens reach the tests, and under what names | | |
| What a failed run stops | | |

- `(required)` Shared Jenkins library (name, repo, version in use), or a Jenkinsfile per repo:
- If shared: which test stages it already provides, and how an app opts in:
- If shared: can an app add its own stages alongside the library's pipeline?
- `(required)` Build command the pipeline runs:
- Can tests on the Jenkins build agents use Docker? Assume no unless someone confirms otherwise. A pipeline that builds an image does not settle it; ask:
- Already filled in; confirm it: post-deploy tests are run by Spinnaker from a separate AWS account. They can call HTTP APIs with JWTs the pipeline passes in, one per service, and cannot connect to the apps' AWS resources (buckets, queues, databases).
- The pipeline can pass in a separate JWT for each service a test needs to call, so a test may use another service's API to create or check data. Services a token is already provided for, the variable each arrives in, and how to ask for another:
- Where Spinnaker pipelines are defined (path in the repo, or UI only):
- `(required)` Non-production environments post-deploy tests may target, one `environments/<name>.properties` file each (its `TEST_ENV` name and app address):
- In each of those environments, which neighbouring services are real and which are stubbed:
- How test data is created in each (through APIs, standing reference data, other), and any standing data tests may read:
- A test-support service in dev and test that tests can call to reach infrastructure, if one exists: its address, what it can read or trigger, and which resources each app's tests may use. Leave blank if there is none:
- Not needed for this rollout, only if a team later adds tests that start at another app: the business flows, where each starts, and where its outcome can be checked:
- `(required)` Does a failed post-deploy run block promotion?

## 6. Conventions from the reference app

- Build tool (Maven or Gradle) and parent POM or convention plugin:
- How test types are separated (JUnit tags, class naming, source sets, modules):
- Report folder for each type, for each build tool in use (Maven and Gradle write to different places):
- Contract tests use Pact with PactFlow:
  - PactFlow base URL, and the Jenkins credential ID for its token:
  - Mode in use (consumer-driven pacts, or bi-directional with an OpenAPI document):
  - How applications are named in PactFlow:
  - How versions and branches are set when publishing (commit, branch name):
  - How pacts and verification results are published (Maven or Gradle plugin, or the pact-broker CLI), pasted from the reference pipeline:
  - Whether `can-i-deploy` is checked before a deploy, and where:
  - Pact JVM version in use:
- Post-deploy framework (Cucumber, REST Assured, Karate, other), and where that code lives (module in the app repo, or a separate repo):

- Each repo that already holds automation tests for these apps: a shared automation repo, a team's own, or a separate acceptance-test repo. Repeat this block for each:
  - Where it is, and who owns it:
  - What it holds (Cucumber features, JUnit or TestNG API tests, browser tests) and roughly how much:
  - How and when its tests are run today, and where their results go:
  - Whether any of those runs count toward an app's credit on the dashboard today:
  - How it gets addresses, tokens and test data, and any standing test records it relies on:
  - The aim is to move each app's own tests into its own repo. This repo then keeps only tests that cross several apps, the true end-to-end flows. Decided by the team.
  - Parked, not part of this campaign: who owns the cross-app suite, when it runs, how it is reorganised, and what rule keeps per-app tests from coming back.
  - Whether this team may open a PR against it to remove its own apps' tests once they are moved, or only list what to remove for its owners:
  - How many green runs in an app's own pipeline before its tests are removed here (default 5):

## 7. Decisions

- Acceptance and e2e are separate sets of scenarios. The standard does not accept the same tests under both types, so no scenario counts for both. In both, the actions and checks (When and Then) call only the app they belong to; a Given step may create data through the service that owns it. An acceptance scenario checks one behaviour with exactly one action; an e2e scenario is a journey of two or more actions on the same thing. They share one post-deploy module and one environment, and are kept apart by folder (`features/acceptance`, `features/e2e`), each with its own runner, pipeline stage, report and upload. Decided by the team.
  - How the reference app tells the two apart, if it has both credits:
- No second deployment or alternate configuration of an app for testing, no mock server in the environment, and no test-only routing in production code. Post-deploy tests run against the one environment as it is. Decided by the team.
- An app whose work is started only by a message, a file or a schedule may be given a trigger operation over HTTP, so its after-deploy tests have a way in. It runs the same code as the real trigger, needs the same token as the rest of the API, and is switched off in production unless the team says otherwise. Decided by the team.
- New component tests and post-deploy tests are written in Cucumber, with steps in business terms. Decided by the team. Unit and contract tests are plain JUnit. Component tests an app already has in JUnit stay as they are.
- Component tests use in-process substitutes (a real PostgreSQL via zonky embedded-postgres, H2 for other databases, embedded Kafka, ElasticMQ, embedded Artemis, WireMock) and no Testcontainers, because the team believes the build servers cannot run Docker for tests. §5 records whether anyone has confirmed that.
- No shared code: build setup, pipeline wiring and test support live in each app's own repo. Nothing shared is created or changed for this work; existing shared pipeline features are used as they are.
- The app to copy the pattern from (harness files, build setup, pipeline stages): a pilot app once it shows credit, or until then a reference app whose harness files carry this skill's stamp (`// test-credit harness v2`; `scripts/harness_drift.py` tells). If none does, write "this skill's copy":
- Stages that can be exempt for an app, and how an exemption is recorded:
- Any app where the standard's owners have agreed in writing that a stubbed run counts for acceptance or e2e (app, what was agreed, by whom):
- Branch naming, commit message and PR conventions:
- Required reviewers:
- Ticket required per PR, and in which project:

## Documents found out of date

Where a document says one thing and a credited repo shows another (a type string, a stage name), the repo is followed. One line each: the document, what it says, what the repos show, and when its owner was told.

-

## 8. Open questions

List each with a best guess. Move the answer into the section above once confirmed.

-
