# <app>

Notes on one app, kept up to date while working on it. Short lines; evidence over prose. Keep every heading, and write "none" under one with nothing to say.

- Type, and who deploys it:
- Versions: Java, Spring Boot, JUnit, build tool:
- How its work is started (HTTP, messages, files, a schedule):
- Is its API secured, and how:
- What it calls and what it stores:
- What it needs in order to start (config server, secrets, profile):
- What its health endpoint reports on (or "none" if it has no health endpoint):
- Checks its build enforces:

## Where each stage stands

Dashboard read at (the time the status tool says its data is from):

| Stage | Dashboard says | What was found | Evidence |
|---|---|---|---|
| unit | | | |
| component | | | |
| contract | | | |
| acceptance | | | |
| e2e | | | |

## In flight

Branches or pull requests by other people that touch a test stage, with who and how recent. Say if only local branches could be checked.

## Work done

One line for each branch and pull request: stage, branch, link or file, state.

## Where its post-deploy tests run

One line each, with who confirmed it or "to confirm": environment name (the `TEST_ENV` file), the app's address there, the name of the pipeline credential holding its token, standing test data the scenarios may use, and what a run may leave behind. The environment file holds the same values for the tests; this is where the next session finds who vouched for them.

## Hand-offs and open questions

## Things the next person should know

Test data and where it comes from, how the harness was adapted, defects found in the app, anything left undone and why.
