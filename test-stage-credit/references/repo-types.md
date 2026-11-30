# Repo types

## Contents

- Why type matters
- The types
- Classifying
- What changes by type

## Why type matters

What kind of repo something is decides whether it is in the campaign at all, which test stages apply, where the after-deploy tests run, and what those tests can reach. Classify every repo before auditing it, so no time goes into scanning a documentation repo or writing a Spinnaker stage for something Spinnaker never deploys.

## The types

| Type | What it is | Stages apply | Built and deployed by |
|---|---|---|---|
| `service` | A long-running app: a Spring Boot service in a container on ECS | Yes | Jenkins builds it, Spinnaker deploys it |
| `lambda` | A function on AWS Lambda | Yes | Jenkins builds and deploys it, start to finish |
| `library` | Code that is published and used by other repos | Only for the stages that make sense, usually unit | Published, not deployed |
| `infra` | Infrastructure definitions only, or build tooling such as a shared Jenkins library | No | Not relevant |
| `test-automation` | A repo of existing automation tests with no app of its own | No; its tests are an input (see `existing-automation.md`) | Not relevant |
| `non-code` | Documentation, configuration or assets | No | Not relevant |
| `unknown` | Could not be told apart | A person decides | A person says |

The deploy paths above are the team's own description. The deploy path matters as much as the type: after-deploy tests run differently when Jenkins does the deploying than when Spinnaker does. Record who deploys each repo in `apps.md`, and treat that column, not the type, as what decides how its acceptance and e2e tests are launched. Contract §5 holds the detail for each path: how the stages are defined, where the tests run from, and what they can reach.

## Classifying

1. Run `python3 scripts/classify_repo.py <repo> [<repo> ...]`. For each repo it prints a type, who appears to deploy it, and the evidence.
2. Record the result in `apps.md`, one row per repo, including the ones that will be left out:

   ```markdown
   | Repo | Type | Deployed by | Stages apply | Why | Dashboard identifier |
   |---|---|---|---|---|---|
   | orders-service | service | Spinnaker | yes | Spring Boot app with a Dockerfile | orders-service |
   | invoice-lambda | lambda | Jenkins | yes | Lambda handler, SAM template | invoice-lambda |
   | terraform-network | infra | | no | Terraform only | |
   | team-docs | non-code | | no | no source code | |
   ```

3. Ask the user to confirm, in one batch:
   - every `unknown`;
   - every repo whose deploy path came back unknown. A service whose Spinnaker pipeline exists only in the Spinnaker UI leaves no trace in the repo, so this is common; say that you will take it as Spinnaker unless told otherwise;
   - every repo where the type and the dashboard disagree, described next.
4. Once confirmed, a repo's type is settled. Classify again only if the repo changes character.

Where type and dashboard disagree:

- The dashboard expects credit from a repo that is `infra` or `non-code`. Tests are not the answer. Tell the user: the fix is to have it descoped on the dashboard. Leave it out of the campaign.
- The dashboard has descoped a repo that looks like a `service` or a `lambda`. Mention it once, in the plan, as information. Descoping is usually right; do not press it.
- A repo that is not on the dashboard at all. Record it in `apps.md` and leave it out unless the user says otherwise.

The classifier judges from file names and text patterns. A repo that holds two things, such as an app with its own Terraform, is classified by the app. Open the repo before accepting a result that looks wrong.

## What changes by type

### service

Everything in this skill applies as written. After-deploy tests are test stages in the Spinnaker pipeline. They run from a separate AWS account and reach the app only through its API, with the JWTs the pipeline passes in.

### lambda

- Unit: as for a service.
- Component: there is no long-running app to start, so `ComponentTestConfiguration` from the harness, which starts a web app on a port, does not apply as it stands. A component scenario invokes the function in-process: build the handler with its real collaborators, replace what is outside it using the same `Dependencies` structure (hand its clients to the handler when building it), hand it an event, and check what it returns and what it did. For a function built on Spring Cloud Function, start the Spring context and call the function bean. Scenarios are still Cucumber. For a function with no Spring at all, the harness classes need trimming: take the methods that register things with Spring out of `Dependency` and `ApiDependency`, and write a small class that builds the handler in place of `ComponentTestConfiguration`. Without Spring Boot's parent the build manages no versions, so import `junit-bom` and give Surefire and Failsafe explicit versions.
- Contract: as for a service, where it calls or is called over HTTP.
- Acceptance and e2e: it depends on what sets the function off.
  - An API in front of it (API Gateway, or a function URL): the post-deploy module works as it is where the API takes a bearer token. A function URL with IAM authorisation needs signed requests instead; record how the pipeline can make them in contract §5. A request filter that signs with the AWS SDK's signer, using the credentials the pipeline already runs under, is the usual way and is not the kind of cloud client the tests are barred from: it signs a request, it does not reach into the app's resources. Not run against AWS here.
  - A file, a queue, a topic or a schedule: there is nothing to call. It can be exercised after deploy if the place the tests run from can reach that trigger (contract §5), through a test-support service, or through a trigger operation as `references/stage-recipes.md` describes. A Lambda has no HTTP stack of its own, so a trigger operation means putting an API or a function URL in front of it: propose that, do not build it unasked. Otherwise mark the stage `N/A?`, note `needs infra reach`, and rely on component scenarios.
- Smoke scenarios: the harness's two smoke scenarios read Spring Boot's health endpoint, which a Lambda does not have. Delete them. A lambda's first post-deploy scenario has to be a real one.
- Pipeline: a Lambda is deployed by Jenkins, so its acceptance and e2e stages follow the Jenkins column of contract §5: stages in the Jenkinsfile, after the deploy to the test environment. Nothing about the Spinnaker path carries over. If a particular Lambda turns out to be deployed some other way, its row in `apps.md` says so and that path's column applies.

Not yet tested: this skill's harness and examples were built and run against Spring Boot services. Nothing in it has been run against a Lambda. Make one lambda a pilot app, expect to adapt, and record the pattern that worked in contract §6 and the app's notes so later lambdas copy it.

### library

Nothing is deployed, so acceptance and e2e do not apply, and component and contract usually do not either. Unit tests do. The dashboard normally descopes the rest; if it does not, tell the user, as for an infrastructure repo.

### infra and non-code

Out of the campaign. They have a row in `apps.md` saying so and why, and no row in the campaign matrix. Do not scan them, audit them, or raise questions about them. One exception: a shared Jenkins library is read, not changed, whenever an app's Jenkinsfile calls it, because that is where the app's stages are. What the library's code says about a test type is not evidence of credit until an app using that stage shows the credit.
