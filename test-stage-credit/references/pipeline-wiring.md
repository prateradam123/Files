# Pipeline wiring: Jenkins, Spinnaker and the results service

## Contents

- The rule
- Existing shared pipeline
- A Jenkinsfile per repo
- Post-deploy stages
- When an upload earns no credit

## The rule

Each test type has its own results folder, and each folder is uploaded once, under one type string. Read contract §2, §3 and §5 before touching a pipeline.

The upload is expected to look like a pipeline stage that names a test type and points at a results folder. Its exact form is never written from memory: paste it from contract §3 and change only what belongs to this app and this stage: the app identifier, the type string and the results path. The pasted call carries the reference app's identifier; left in, this app's results are credited to the reference app. Copy the call and nothing else: if the reference's stage also runs a shell command, contacts another host or binds a credential that the contract does not record, leave it out and ask about it.

Contract §3 has a column for each deploy path, and separate rows for tests in the build and tests after deploy. Take the cell for this app's path, from its row in `apps.md`, and for the kind of test being wired. What earns credit on a Spinnaker-deployed service may be configured quite differently on a Jenkins-deployed Lambda, so never reuse one path's configuration on the other. If the cell that is needed is empty, or filled only from a document, do not write the reporting. Fill the cell from a credited repo on that path, or from the person who owns the answer, first; a guess here produces stages that run and earn nothing. The tests themselves do not wait: ship them without reporting and record the hand-off, as SKILL.md describes under "Start here".

## Existing shared pipeline

This work does not create or change shared pipeline code (contract §7). If the apps already build through a shared Jenkins library that another team owns:

- Use what it already offers. If it has a test stage or results-service upload that an app has not switched on, switching it on is the whole fix. First check that the stage fits the app's build: the command it runs and the results path it reads must match what the app's build produces. A library stage that makes the same call with the same type value as a credited pipeline counts as verified; say in the PR if no app has yet been seen earning credit through that stage.
- Where it offers nothing for a stage, add the stage and upload in the app's own Jenkinsfile, alongside the library's pipeline.
- If the library controls the whole pipeline and an app cannot add its own stages, the wiring cannot be done from the app's repo. Mark the cell `BLOCKED` and tell the user exactly which stage and upload the library would need. That is a request for the library's owner, not something to work around.

## A Jenkinsfile per repo

Shape of the build stages, for a Maven app using the setup in `stage-recipes.md`:

```groovy
stage('Build and test') {
  steps {
    sh 'mvn -B clean verify'   // keep whatever build command this pipeline already runs
  }
  post {
    always {
      junit allowEmptyResults: true, testResults: 'target/surefire-reports/TEST-*.xml, target/component-reports/TEST-*.xml, target/contract-reports/TEST-*.xml'
      // UPLOAD type=<unit string>       results=target/surefire-reports/TEST-*.xml
      // UPLOAD type=<component string>  results=target/component-reports/TEST-*.xml
      // UPLOAD type=<contract string>   results=target/contract-reports/TEST-*.xml
    }
  }
}
```

Replace each `UPLOAD` comment with the call from contract §3. That is the shape after the build has been split by type. For an app whose existing integration tests still run under Spring Boot's default Failsafe execution, a reporting-only PR uploads `target/failsafe-reports/TEST-*.xml` as they are; the split comes with the first PR that adds tests. For Gradle, the folders are `build/test-results/test`, `build/test-results/componentTest` and `build/test-results/contractTest`, and the build command is the app's own, normally `./gradlew clean build` (or `check`). A Maven reference app still supplies the upload call and the type strings; only the command and the results paths change. In a build with several modules each module writes its own folders, so use `**/target/...` (or `**/build/...`) in both the `junit` step and the uploads.

Notes:

- Uploading inside `post { always { ... } }` reports failing runs as well. Follow contract §3 if the reference uploads only on success. A failing unit test stops the build before component and contract tests run, so their folders are not written on that run; that is expected.
- If the reference app uses a separate Jenkins stage per test type, match it; the dashboard or the team may rely on stage names.
- A stage limited with `when { branch 'main' }` works only in a multibranch job; in a plain pipeline job it is silently skipped. Check the job type before adding one, and copy the reference's condition if it has one.
- Tokens and other secrets reach a stage only through `withCredentials` or `environment { X = credentials('id') }`, inside a single-quoted `sh` string, so Jenkins masks them and Groovy does not expand them. Never put one in a `-D` option or a double-quoted string.
- Keep whatever the existing Jenkinsfile already does (static analysis, image build, publish). Add to it; do not restructure it.
- Each test type runs once per pipeline run. Any other Maven call at `verify` or later (`install`, `deploy`) would run the component and contract tests again, so give it `-DskipTests`. In Gradle, publish with a task that does not depend on `check`, or pass `-x` for each test task.
- Where the reference pipeline has a stage per test type, give each stage only its own type, and make sure every type still has a stage: splitting one `verify` stage into several drops whichever type nobody gave a stage of its own. Keep a credited stage's name and upload as they are. Use `clean` in the first stage only, so later stages keep what was compiled and reported:

  ```
  Unit:       mvn -B clean test
  Component:  mvn -B verify -DskipUnitTests -DskipContractTests
  Contract:   mvn -B verify -DskipUnitTests -DskipComponentTests
  Publish:    mvn -B deploy -DskipTests
  ```

- Lines that are not reporting, such as compiling the acceptance module, setting `pact_do_not_track`, or widening the `junit` step to the new results folders, do not wait on the contract. Give the `junit` step `allowEmptyResults: true` while a folder may still be empty.
- The stages that run after-deploy tests may be added to a Jenkinsfile once the user or the contract has said how such tests run on that path. Say in the PR what a failing run will stop. Their reporting still waits on the contract.
- Once the app has an `acceptance-tests/` module, add `mvn -B -q -f acceptance-tests/pom.xml test-compile` to the build stage. A step class that does not compile is then caught in the build, not after a deploy.

## Post-deploy stages

Post-deploy tests need a deployed target, so they run after the deploy, and they run differently depending on who does the deploying. Take the deploy path from the repo's row in `apps.md`, not from its type:

- Deployed by Spinnaker, as services are: acceptance and e2e are test stages in the app's Spinnaker pipeline. They run from a separate AWS account, with JWTs passed in so the tests can call APIs.
- Deployed by Jenkins, as Lambdas are: acceptance and e2e are stages in the app's Jenkinsfile, after the deploy to the test environment. Where they run from, what they can reach, and how tokens arrive are recorded in contract §5 and may all differ from the Spinnaker path.

Contract §5 has one column per deploy path. Use the column for this app's path, and copy the stage definition from the reference repo named there. Never carry a stage definition, a variable name or an assumption about reach from one path to the other.

What the stages have to do, however they are launched:

- One stage per test type, both against the same environment, so the results service sees an acceptance run and an e2e run:

  ```
  Acceptance stage:  mvn -B -f acceptance-tests/pom.xml clean test -Dtest=RunAcceptanceTest
                     results: acceptance-tests/target/cucumber-reports/acceptance.xml   type: <acceptance string>

  E2E stage:         mvn -B -f acceptance-tests/pom.xml clean test -Dtest=RunE2eTest
                     results: acceptance-tests/target/cucumber-reports/e2e.xml          type: <e2e string>
  ```

- Each stage sets `TEST_ENV` to the environment it tests (it picks `acceptance-tests/src/test/resources/environments/<name>.properties`, which holds the addresses and standing test data) and passes the tokens as masked environment variables: `API_TOKEN` for the app, and `NAME_TOKEN` for each other service a Given step calls. Nothing else: addresses live in the reviewed environment file, not in pipeline settings. Where the team's credentials use other variable names, map them in the stage. The run refuses an environment whose file lacks `env.allows-test-data=true`, or whose name starts with `prod`. The base URL is fixed to the non-production environment. Do not make it a free-text parameter: these tests create data, and nothing else stops them being pointed at production.
- Each stage sets its test type and points at its own results file, in the form contract §3 records, and uploads it in its own `post { always { } }` before the next stage starts: both commands use `clean`, so the e2e run deletes the acceptance report. A stage with no report at all died before Cucumber started; read its log.
- The tests are run from the same commit that was deployed, not from the tip of the default branch.
- If the acceptance stage fails, skipping the e2e stage is acceptable: a service that fails its own acceptance tests is not ready for e2e.
- Whether a failure stops promotion is recorded in contract §5. Acceptance failures normally should.

Where the stages are defined:

- If pipelines are defined as code in the repo, make the change in the PR.
- A credited app that keeps its Spinnaker pipeline in its repo is the example for that path, even when the app in hand has its pipeline only in the UI. Copy its test stages into the hand-off as they are, except how the tests find the app: an example that passes `BASE_URL` (or another address variable) predates the environment files. When the stage calls a shared job with a fixed list of parameters, change nothing in the job: add `-Dtest.env=<name>` to the command it runs (the harness reads it as it reads `TEST_ENV`), keep the token parameter as it is, and leave out the address parameter, or keep it if the job requires it (the harness ignores it). Find which variable the job puts the token in by reading the example's own tests (what they read with `System.getenv`); if it is not `API_TOKEN`, say so in the hand-off as the one thing to confirm with the job's owner. Change what belongs to this app (the app identifier, the address, the token credential, the repo) and mark each of those for whoever makes the change to confirm. Keep the example's choice of what a failure stops unless the user says otherwise.
- If nobody yet knows how such a stage is defined, the hand-off says what the stage has to do (the command, the variables, the results file) and lists its results-service settings as open questions, with who can answer.
- If they exist only in the Spinnaker UI, the change cannot come from the repo. Put the exact stage settings (the Spinnaker stage type, normally a Jenkins stage that starts a named job, and that job's commands, variables, test type, results path, position in the pipeline, failure behaviour) in the PR description as a hand-off, and track it in the matrix Notes. The cell stays `PR` while the PR is open. Once it is merged, set the cell to `BLOCKED`, naming the hand-off, until someone confirms it is done and credit shows.

## When an upload earns no credit

Start with what needs no build log: compare this app's upload lines with those of an app that shows the credit, value for value. A different type value or app identifier is the most common cause, and the repo scan lists upload lines that carry no known type. Then check in this order. Where build logs cannot be read, say which checks were skipped and ask someone who can read them.

| Check | How | Typical cause |
|---|---|---|
| Did the stage run? | Build log for the stage and its test counts | Stage skipped on this branch, or tests filtered out by tag |
| Were results found? | `junit` step output; list the results folder | Wrong glob; results written to a different folder |
| Did the upload run and succeed? | Build log around the upload call | Missing credential, wrong parameter, step inside a block that did not run |
| Is the type string exact? | Compare with contract §2 character by character | Case, spacing, singular or plural |
| Does it meet the credit bar? | Compare results with contract §4 | Failing tests, too few tests, run too old, wrong branch or environment |
| Is it the right app identifier? | Compare the upload's app parameter with `apps.md` | Results credited to a different or misspelled app |
| Has the dashboard caught up? | Wait the lag in contract §1, then re-pull | Reporting delay |

If contract credit comes from PactFlow (contract §2), check these instead of the upload rows:

| Check | Typical cause |
|---|---|
| Did the pipeline publish on every build, with branch and version set? | Publishing only runs locally, or only on some branches, so providers cannot verify before merge and the dashboard's branch has nothing |
| Is the app's name in PactFlow the one the dashboard expects? | Name differs from the dashboard identifier in `apps.md` |
| Are version and branch set as contract §6 describes? | Published without a branch, or with a version the dashboard cannot tie to a build |
| Is there a successful verification, not just a published pact? | Consumer published but the provider never verified, or verification failed |
| Is the token valid for publishing? | Read-only token; publish step failed quietly |

If none of these explains it, stop and take it to the user with the build link and what was ruled out. That is a question for whoever owns the results service.
