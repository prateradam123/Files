# test-credit harness v2
Acceptance and e2e scenarios are separate sets. A feature file lives in exactly one of these folders,
and that decides which run it belongs to. Nothing counts for both.

Every When and Then calls only this app.

- `acceptance/`: one behaviour per scenario. Exactly one action (one When step, with no And or But after it) and what it leads to.
  Cover each operation's main success, and only the refusals callers rely on. Edge cases belong in
  unit and component tests.
- `e2e/`: journeys. Two or more actions in a row on the same thing, each using what the one before
  produced: place an order, look it up, cancel it, look it up again.

Each folder ships with a `smoke.feature` that needs no test data, so both runs have something real
from the first deploy.

If this app's operations cannot form a journey (it has one operation, or only unrelated ones), its
e2e test is a single-action scenario tagged `@single-action`. It must be a different test from every
acceptance scenario, and must check the part of the answer that comes from a real dependency.

## Where things live

Step classes are shared by both runs. Each folder under `steps/` is one area of the app (smoke, orders...); a
step belongs to the area it talks about, and a Then step that fits every area goes in `AnswerSteps`.

- `support/AppClient`: the deployed app. Every When and Then calls it; it records each answer in the
  scenario's `ScenarioContext`, and Then steps check `context.last()`. Rename it after the app (ADAPT).
- `support/ScenarioContext`: ids of what this scenario created ("the order") and the last answer. One per scenario.
- `support/Cleanup`: a step that creates data calls `cleanup.afterwards(...)` straight away, before any check.
  Cleanup runs newest first after every scenario. If a cleanup fails, a passing scenario fails and a failing
  one logs it.
- `support/Unique`: every name, sku or reference a scenario creates comes from `Unique.name("WIDGET")`, so
  scenarios never see each other's data, whether they run in parallel or two pipeline runs overlap.
- `support/ServiceClient`: another service, for a Given step that creates data it owns: `new ServiceClient(env, "policy")`
  (service.policy.url in the environment file, POLICY_TOKEN from the pipeline). See `steps/PolicySteps`.
- `support/TestEnvironment` and `environments/NAME.properties`: addresses and standing test data, picked with
  TEST_ENV. Tokens come only from environment variables (API_TOKEN, NAME_TOKEN).
- `support/RunGate`: runs once per run, before any scenario: refuses a bad environment or an expired token,
  and checks the app answers on its health path. If it fails, no scenario runs and there is one message to read.

## Rules for a scenario that creates data

1. Name what you create with `Unique.name(...)`.
2. Register its removal in `Cleanup` immediately after creating it.
3. Never read data you did not create in this scenario, except the standing records in the environment file (`env.data("customer")`).
4. Call `AppClient.post(path, body)` for a request with a body and `postAction(path, pathParams...)` for one without.

Scenarios run one at a time; `junit-platform.properties` says how to switch parallel on once rule 1 holds everywhere.
