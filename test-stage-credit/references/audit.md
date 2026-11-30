# Reading a repo, classifying its stages, and the campaign matrix

## Contents

- Two records, kept apart
- The campaign matrix
- Who decides what is in the campaign
- Work already in flight
- Classifying a stage
- What to search for, per stage
- Reading the pipeline

## Two records, kept apart

- `dashboard.md` is a snapshot of the credit dashboard: one row per repo, each stage holding the dashboard's official status, copied exactly. The agent rewrites it from the status tool. Nobody edits it by hand, and it is not the tracker. The real dashboard is the reference; this file only lets the campaign compare against it.
- `matrix.md` is the campaign matrix: what the team decided to do, and where each piece stands. It is the team's own record, and it is what goes on the shared tracker page.

The campaign matrix is not a copy of the dashboard. The dashboard is an input: the team reads it, decides what to do about it, and tracks that.

## The campaign matrix

```markdown
# Test-credit campaign (updated 2026-01-15)

| App | Type | Deployed by | unit | component | contract | acceptance | e2e | migration | Claimed by | Notes |
|---|---|---|---|---|---|---|---|---|---|---|
| orders-service | service | Spinnaker | | MISSING | MISSING | PR https://.../41 | | | | Maven; provider + consumer |
| invoice-lambda | lambda | Jenkins | WIRING | DONE | | MISSING | MISSING | | | e2e is descoped on the dashboard; the team wants it anyway |
```

A blank cell means that stage is not part of the campaign: the dashboard already shows it as met, or it is descoped, or the team chose to leave it. A repo with nothing to do, such as an infrastructure repo the dashboard has descoped entirely, has no row.

Otherwise a cell holds one of the campaign's words:

| Word | Meaning |
|---|---|
| `MISSING` | To do. No tests of this kind exist. |
| `WIRING` | To do. Tests exist, but nothing reports them to the dashboard. |
| `MERGED` | The PR is merged and the campaign is waiting for the dashboard to show the credit, or for someone to read a build log. Not an open PR, and not finished. |
| `PR <link>` | A PR from this campaign is open. Hand-offs it depends on go in Notes. |
| `TAKEN <branch or PR>` | Someone outside the campaign already has a branch or PR covering this stage. The campaign leaves the whole app alone until a person says what to do with it. |
| `BLOCKED` | Cannot progress, or merged but the result still waits on a hand-off. The reason is in Notes. |
| `N/A?` | The stage appears not to apply; waiting on a human decision. |
| `DONE` | Finished and confirmed, as described below. |

Where the team is moving out of a shared automation repo, the matrix has one more column, `migration`, after `e2e`. It uses `TODO`, then `PR`, `BLOCKED` and `DONE`, and tracks moving that app's existing tests into its own repo; see `references/existing-automation.md`. The dashboard has no such column, and the dashboard comparison ignores it.

Evidence for each app (what was found, and where) goes in its notes file, `apps/<app>.md`, not in the matrix. Put the build tool, the pipeline style and the app's contract role in the Notes column, and `smoke only` while an app's post-deploy suite is still just the harness smoke scenarios. A campaign that uses a shared tracker has the `Claimed by` column; see `references/campaign.md`.

## Who decides what is in the campaign

People do. The agent drafts the matrix in Plan, and after that it changes a cell's state as work moves, but it never adds a stage to the campaign or takes one out.

- To add work, a person writes `MISSING` in a blank cell. That is how the team asks for something the dashboard does not require: a stage the dashboard has descoped but the team still wants, or a stage that is met on a smoke test alone. The agent works out whether tests already exist when it gets there.
- To drop work, a person clears the cell, or lists the app under `skip_apps`.
- Descoping on the dashboard is usually right. Do not question it, suggest reversing it, or list a descoped stage under "Needs a person". A library with nothing to deploy and an app with no neighbours are descoped for good reasons.

When a campaign cell is `DONE`:

- For a stage the dashboard counts: when the dashboard shows it with a status that means credit is earned (contract §1). A merged PR is not enough.
- For a stage the dashboard does not count, because it is descoped there: when the tests are merged and have run in the pipeline. Say in Notes that the dashboard does not count it.

What the dashboard comparison is for. When `dashboard.md` is present, `scripts/next_items.py` compares the two and prints four lists. None of them changes the campaign by itself:

| List | Meaning | What to do |
|---|---|---|
| `confirm_done` | The dashboard now shows a campaign cell as met | Check, then mark it `DONE` |
| `gaps_not_in_campaign` | The dashboard shows a stage as not met, and the campaign leaves it blank | Report it. A person decides whether to add it. A stage that lost credit is the important case. |
| `beyond_credit` | The campaign includes a stage the dashboard has descoped | Nothing to fix. Report its count separately from credit work. |
| `done_but_dashboard_disagrees` | The campaign says `DONE`, the dashboard says not met | Investigate: reporting lag, or a regression |

## Work already in flight

Before classifying anything as `MISSING` or `WIRING`, check whether somebody is already doing it. A stage can look missing on the default branch while a colleague's branch, or an earlier run of this skill, has it half done.

1. Run `python3 scripts/find_inflight.py <repo>` (it accepts many repos). It fetches, then lists every unmerged branch that touches a test stage or the pipeline, on the remote or only in this clone, with the stages it covers, who last committed, how old it is, and whether it is this skill's own (`own`). On a clone with no remote it reports the local branches and says so. Pass `--no-fetch` to skip the fetch. It exits 1 if it could not read a repo; do not treat that as "nothing in flight".
2. For each branch it lists, check Bitbucket for an open PR from that branch.
3. Set the cell:
   - An open PR, or a branch committed to within the last 30 days: `TAKEN`, with the PR or branch name. Put who and how old in Notes.
   - A branch from this campaign (its name starts with `test-credit/`): this is the campaign's own unfinished work, not `TAKEN`. Set the cell to `PR` if it has one, or leave it and note the branch so Fix continues from it.
   - An older branch with no PR: leave the cell as it would otherwise be, and note the branch. It may be abandoned, but Fix should look at it before writing the same tests again.
4. Every `TAKEN` cell goes on the "Needs a person" list, addressed to the branch's last author: is this still active, will it be finished, or should the campaign take it over? Never build on, rebase, or close someone else's branch without that answer.

The finder judges by file paths and branch names, so it can miss a branch that keeps its tests somewhere unusual. It reports branches only; whether one has a PR comes from Bitbucket.

## Classifying a stage the dashboard shows as not met

Ask three questions in order and stop at the first "no":

1. Do tests of this kind exist? No: `MISSING`.
2. Does a pipeline run them? No: `WIRING` (not run). Build the app to be sure; reading the build file is not enough. Tests that run but write their results somewhere the upload does not read, such as `target/failsafe-reports`, are `WIRING` too.
3. Do the results reach this stage's credit source (contract §2): uploaded to the results service under the exact type string, or for a PactFlow-credited stage, published to PactFlow under the app's name? No: `WIRING` (not published, or wrong type or name).

If all three are yes and there is still no credit, compare the results with the credit bar in contract §4 (failing tests, too few tests, stale run) and record `WIRING` with that reason.

Teams often have the right tests under another name. `@SpringBootTest` classes called "integration tests" that start the whole app with dependencies faked are component tests; that cell is `WIRING`, not `MISSING`.

## What to search for, per stage

`scripts/scan_repo.py` looks for the signals below and reports them as JSON, so start from its output. This section explains what it matched, and what to check by hand when a result looks wrong.

What the scan handles: tags and annotations inherited from a base class or a home-made annotation, multi-module builds, and tests in separate source sets. What it cannot see: tests generated at build time (Spring Cloud Contract provider tests show up as contract files, not classes), post-deploy tests in a different repo, and pipeline stages defined inside a shared library.

Its `contract_role` counts the classes that use an HTTP client, not the services called: one class can call several. Its `other_tests` output lists slice tests and other Spring tests separately. They are not counted toward any stage; decide where they belong using the notes below.

Check the build tool first: `pom.xml` means Maven, `build.gradle` or `build.gradle.kts` means Gradle. In a multi-module build, check every module.

### Unit

Test classes that use no Spring test support:

```bash
rg -l "@Test" src/test/java \
  | xargs rg --files-without-match "@SpringBootTest|@WebMvcTest|@DataJpaTest|SpringExtension"
```

Record the count, and open a few. Tests that assert nothing about the app, such as arithmetic on literals or a lone context-loads test, are not tests. For a stage the dashboard does not credit, the stage is `MISSING`. For a stage it already credits on such tests, leave the cell as credited, write `hollow` in Notes with the tests named, and tell the user once; replacing them is work only when the user asks for it. A handful of real tests for a large service is `WIRING` or `MISSING` depending on the credit bar.

### Component

- Cucumber run in-process: a class with `@CucumberContextConfiguration` and `@SpringBootTest`, with feature files in the same module. The scan reports these under the component stage's `cucumber` entry, with a scenario count.
- `@SpringBootTest`, especially with `webEnvironment`
- `@AutoConfigureMockMvc`, `@AutoConfigureWireMock`, `TestRestTemplate`, `WebTestClient`
- WireMock (`org.wiremock`, `com.github.tomakehurst.wiremock`) or Testcontainers (`org.testcontainers`) dependencies
- `@Tag("component")`, classes named `*ComponentTest` or `*IT`, folders or source sets named `component`, `componentTest` or `integrationTest`
- The failsafe plugin (Maven) or an extra `Test` task (Gradle)

Slice tests (`@WebMvcTest`, `@DataJpaTest`) start only part of the app. Note them as a head start; whether they count is up to the standard's definition.

### Contract

- Pact (the team's framework): `au.com.dius.pact` dependencies, `@Pact`, `@PactTestFor`, `@Provider`, `@PactBroker`, a `pacts/` folder, PactFlow settings in the build or pipeline
- Spring Cloud Contract (not the team's framework; report it if found): `spring-cloud-starter-contract-verifier`, `src/test/resources/contracts/`, `@AutoConfigureStubRunner`
- In the pipeline: a step that publishes pacts or verification results to PactFlow. Tests that run but never publish are `WIRING`, with that noted.

Also record the app's role, because it decides which contract tests it needs:

- Provider: it has `@RestController` endpoints or publishes messages that other apps use.
- Consumer: it calls other services (`RestTemplate`, `RestClient`, `WebClient`, `@FeignClient`) or listens to their messages.

An app with neither role is an `N/A?` candidate.

### Post-deploy (acceptance and e2e)

- Cucumber (`io.cucumber`, `*.feature`), REST Assured (`io.rest-assured`), Karate, or a browser driver for UI apps
- The scan counts post-deploy scenarios per folder (`acceptance`, `e2e`, `unsorted`). Acceptance and e2e are separate credits, so classify each on its own: an app with only acceptance scenarios is `MISSING` for e2e. It also lists `misfiled` scenarios (an acceptance scenario without exactly one action, or an e2e scenario with fewer than two; the harness's `smoke.feature` files are exempt and counted under `smoke_scenarios`, and e2e scenarios tagged `@single-action` are listed under `single_action_e2e`; check that each of those belongs to an app whose operations cannot form a journey) and `duplicated_in_both` (the same steps in both folders). Both lists must be empty: the same test may not count for both types, and each must have the shape of its type. An acceptance scenario has one `When` and no `And` or `But` after it. Only the harness's own smoke scenarios are exempt, and a Feature-level `@single-action` exempts nothing. Features in a module with `@CucumberContextConfiguration` and `@SpringBootTest` are counted as component whatever their folder is called, with a warning to look at. The scan only counts steps. It cannot tell whether a journey's actions act on the same thing, so read each journey as well.
- Modules or folders named `acceptance*`, `e2e*`, `functional*`, `system-test*` or `bdd`
- Tests that read a base URL from a property or environment variable and do not start the app in-process
- A separate repo such as `<app>-acceptance-tests`; search the Bitbucket project, not just the app repo

## Reading the pipeline

- Jenkinsfile: list the stages, then search for the upload call from contract §3 and each type string from §2.

  ```bash
  rg -n "stage\(|@Library|junit " Jenkinsfile
  ```

- Shared library: if the Jenkinsfile is a few lines calling a library pipeline, the stages live in the library. Read it at the pinned version, and note which test stages the app has switched on.
- Spinnaker: read the pipeline definition at the path in contract §5 and look for a Jenkins stage after each deploy stage. If pipelines exist only in the UI, ask the user for an export of the pipeline JSON; do not assume the stage is missing.
- Post-deploy jobs sometimes live in a separate Jenkinsfile (`Jenkinsfile.acceptance`) or a job defined outside the repo. Check both before recording "not run".
