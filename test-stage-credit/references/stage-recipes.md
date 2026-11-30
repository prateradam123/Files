# Stage recipes for Java/Spring

## Contents

- Before you start
- The harness
- Splitting results by type (Maven, Gradle)
- Unit
- Component (the structure, rules, things already worked out)
- Contract
- Post-deploy (acceptance and e2e)

## Before you start

The reference app's conventions in contract §6 override everything here. These recipes are the fallback for when the reference has no example, or for an app whose build differs from it.

The requirement that drives the build setup: **each test type writes its results to its own folder**, so each folder can be uploaded under exactly one type.

## The harness

`assets/harness/` holds ready-made test support files. Copy them into the app before writing that stage's tests, so the app's own tests only have to describe behaviour. Once copied they are ordinary source files that belong to the app: not a library, nothing to publish, nothing shared between apps.

| Stage | Harness files | Copy to |
|---|---|---|
| Component | Everything in `component/`, including its `dependencies/` folder | `src/test/java/<app's base package>/component/` |
| Contract, provider side | `contract/ProviderPactTest.java` | `src/test/java/<app's base package>/contract/` |
| Post-deploy | The whole `acceptance-tests/` folder | The root of the app's repo |

To install:

1. Copy the files. Take them from the app that contract §7 names as the one to copy the pattern from, if there is one; otherwise from this skill. A credited app whose harness is older or unstamped is still the example for the build and pipeline wiring, but not for the harness files: take those from this skill. Where the two differ in more than comments, say so in the PR; for a file marked "nothing to adapt", prefer this skill's copy unless contract §6 records why the team's differs. Copy the harness, not that app's scenarios.
2. Replace `com.example.app` with the app's base package everywhere in them, and move the acceptance classes into the matching folder.
3. Leave out what the app does not have. For the component harness that means deleting the class files too: `S3Dependency.java` and `InMemoryS3.java` for an app without S3, the database manager it does not use (`PostgresDependency.java` for an app on another database, `SqlDatabaseDependency.java` for one on PostgreSQL, both for one with no relational database), and `ApiDependency.java` with its fields for one that calls no HTTP service. Copy a file from `component-optional/` only for an app that uses it: Kafka, SQS (from `boot2/` for Spring Cloud AWS 2), JMS, MongoDB, Redis, a login service that issues JWTs, or a `Clock`. Never add a library to the app to make an unused harness class compile.
4. Keep the first line of each file, `// test-credit harness v2` (or `#` for properties and feature files): `scripts/harness_drift.py` uses it to tell which version an app has. Make the changes marked `ADAPT` in each file. Leave everything else as shipped, so the files stay recognisably the same in every app. Leave the `ADAPT` comments in place afterwards, reworded where needed so they are still true; they show the next reader which lines are app-specific. A file with no `ADAPT` comment has nothing to adapt.
5. Add the dependencies listed in that stage's section below.

Versions. The harness needs Java 11 or later and JUnit 5. The component files ran here, unchanged apart from the package, on Spring Boot 3.4 with Java 21 and on Spring Boot 2.7 at Java 11 with the older Surefire and Failsafe 2.22; Boot 3.5 and 4 were not run. Check the app's versions before copying it in:

- Steps call the app with REST Assured through `AppClient`, which sends each request exactly once, also when the app answers 503 or drops the connection (checked). Spring Boot manages its version on both 2.7 and 3.x.
- `PostgresDependency` runs a real PostgreSQL inside the test's JVM from the zonky embedded-postgres binaries: no Docker, and it starts as root too (checked, about 2.5 seconds). The PostgreSQL major version is the version of `embedded-postgres-binaries-bom` pinned in the build (16.9.0 means PostgreSQL 16): change that one number to match production (other versions are on Maven Central; 13.21.0 ran here for PostgreSQL 13). The binaries jar must be reachable from the build, through the company's Maven mirror if there is one. It ships x86-64 binaries; a laptop or agent on ARM adds the arm64v8 binaries artifact at test scope (named in the example build files, not run here).
- `component-optional/KafkaDependency.java` needs spring-kafka-test 3.1 or later (Boot 3.2 or later). Its comment gives the variant for older apps, which was not run here.

- Java 8: not run here. The harness uses Java 9 to 11 library calls, and WireMock 3 and current Pact need Java 11 or 17; expect to use older lines of both. Make the first such app a pilot and record what worked in contract §6.
- A JUnit 4 app (Boot 2.7 apps often have only JUnit 4 and the vintage engine): add `org.junit.jupiter:junit-jupiter` at test scope explicitly, since the Cucumber engine and the shipped classes need JUnit 5. The vintage engine keeps the existing tests running (checked on a Boot 2.7 app).
- Examples in this file use text blocks and records, which need Java 15 and 16. Write them the long way for an older app.

Where the component run's settings live. The app's own `application.yml` is loaded as it is in production. On top of it come two things, and nothing else: the addresses of the stand-ins, which `Dependencies` supplies because their ports are chosen at run time, and a short list in `@SpringBootTest(properties = {...})` on `ComponentTestConfiguration`, each with an `ADAPT` comment saying why. There is no separate settings file and no test profile, so a reader sees in one place how the run differs from production.

Starting the app. A component test starts the whole app, so anything it reaches for at start-up has to be switched off or replaced: a config server, a secrets store, service discovery, tracing. Use the app's existing local or test profile if it has one; otherwise set the properties that switch each off in `@SpringBootTest(properties = {...})` on `ComponentTestConfiguration`. What worked in trials of this skill:

- Migrations stay on: with a real PostgreSQL the app's own Flyway or Liquibase migrations build the schema, as in production, and are tested with it. An app with no migrations and `ddl-auto: validate` sets `spring.jpa.hibernate.ddl-auto=create` in the properties list. Only an app on H2 (another database) may need migrations switched off; say so in the PR.
- A scheduler: set the job's cron property to `-`.
- An app with its own `src/test/resources/application.yml` (or `.properties`): Spring Boot reads only the first file of that name on the classpath, so the team's test copy would hide the real one, and the component run would lose every production setting it leaves out, such as timeouts and size limits. `TheAppsOwnSettings` puts the real file back for the component run only; the team's tests still read their copy. The component run then no longer gets what that copy switched off, such as migrations, so list those overrides on `ComponentTestConfiguration` yourself. A step that needs a value the run sets, such as a bucket name, reads it from the same place rather than repeating it from the team's file.
- A message listener the app's own test settings switch off (`spring.kafka.listener.auto-startup=false` or similar): switch it back on for component tests, since scenarios drive it.
- A config server the app imports with `spring.config.import=configserver:...` in its own `application.properties`: that import cannot be switched off by a property. Point `spring.config.location` at a test-only folder so the app's own file is not read, set `spring.cloud.config.enabled=false`, and supply in the test the settings the config server would have given, including the app's name.
- An app that checks JWTs: `assets/harness/component-optional/LoginDependency.java` stands in for the login service. It publishes a signing key, and gives steps real signed tokens with whatever scopes a scenario needs, an issuer, audience and other claims where the app checks them, and forged, expired and wrong-audience ones. Do not change how the app starts in production to suit the test.

If an app already has a working equivalent, such as its own Cucumber setup that starts the app with fakes, plain JUnit component tests, or an existing acceptance module, keep it. Do not add a second one beside it.

What was run here:

- The component files exactly as shipped, apart from the package name, ran eight Cucumber scenarios in Maven against a sample app with two HTTP neighbours, S3 and a relational database, with the Spring context started once, on both versions above. The Groovy and Kotlin Gradle build files split the same tests into their three folders.
- Not run in this form: an app without S3, and an app without a database. An earlier version of the harness ran both.
- The provider Pact file is skipped without a broker and fails clearly when the branch is missing; it was not run against PactFlow. The acceptance module ran its smoke scenarios against a local stand-in.

## Splitting results by type

The build sorts tests by tag. Plain JUnit tests carry `@Tag("component")` or `@Tag("contract")`, and unit tests carry no tag. Cucumber scenarios take their tag from the feature file: every component feature file starts with `@component` on its first line.

The Cucumber runner class is named `Run...IT`. That name keeps it out of the unit test run, and the setups below exclude `Run*IT` from the contract run, so component scenarios are reported once, in the component folder.

Both setups below were run on Spring Boot 3.4 with Maven 3.9 and Gradle 8.14, and produced one results folder per type. The pieces go in several places in a build file, and merging them by hand is where most mistakes happen: `assets/harness/build/pom.example.xml` and `build.gradle.example` are complete working files that show every piece in place, including the Cucumber BOM and the test dependencies.

### Maven

Unit tests run under Surefire. Component and contract tests each run under their own Failsafe execution, later in the build. A switch per type lets any one be skipped or run alone.

In `<properties>`:

```xml
<skipTests>false</skipTests>
<skipUnitTests>${skipTests}</skipUnitTests>
<skipComponentTests>${skipTests}</skipComponentTests>
<skipContractTests>${skipTests}</skipContractTests>
```

In `<build><plugins>`:

```xml
<plugin>
  <groupId>org.apache.maven.plugins</groupId>
  <artifactId>maven-surefire-plugin</artifactId>
  <configuration>
    <excludedGroups>component,contract</excludedGroups>
    <skipTests>${skipUnitTests}</skipTests>
  </configuration>
</plugin>
<plugin>
  <groupId>org.apache.maven.plugins</groupId>
  <artifactId>maven-failsafe-plugin</artifactId>
  <executions>
    <execution>
      <id>default</id>
      <phase>none</phase>
    </execution>
    <execution>
      <id>component-tests</id>
      <goals><goal>integration-test</goal><goal>verify</goal></goals>
      <configuration>
        <groups>component</groups>
        <skipTests>${skipComponentTests}</skipTests>
        <includes>
          <include>**/*Test.java</include>
          <include>**/*Tests.java</include>
          <include>**/*IT.java</include>
        </includes>
        <reportsDirectory>${project.build.directory}/component-reports</reportsDirectory>
        <summaryFile>${project.build.directory}/component-reports/failsafe-summary.xml</summaryFile>
      </configuration>
    </execution>
    <execution>
      <id>contract-tests</id>
      <goals><goal>integration-test</goal><goal>verify</goal></goals>
      <configuration>
        <groups>contract</groups>
        <skipTests>${skipContractTests}</skipTests>
        <includes>
          <include>**/*Test.java</include>
          <include>**/*Tests.java</include>
          <include>**/*IT.java</include>
        </includes>
        <excludes>
          <exclude>**/Run*IT.java</exclude>
        </excludes>
        <reportsDirectory>${project.build.directory}/contract-reports</reportsDirectory>
        <summaryFile>${project.build.directory}/contract-reports/failsafe-summary.xml</summaryFile>
      </configuration>
    </execution>
  </executions>
</plugin>
```

`mvn -B verify` then writes:

| Type | Folder |
|---|---|
| unit | `target/surefire-reports/TEST-*.xml` |
| component | `target/component-reports/TEST-*.xml` |
| contract | `target/contract-reports/TEST-*.xml` |

What each command runs. Each row was run here:

| Command | Runs |
|---|---|
| `mvn test`, `mvn package` | Unit only. The app is never started. |
| `mvn verify`, `mvn install`, `mvn deploy` | Everything, once each. The app starts once for all component scenarios. |
| `mvn verify -DskipITs` | Unit only |
| `mvn verify -DskipUnitTests -DskipContractTests` | Component only |
| `mvn verify -DskipUnitTests -DskipComponentTests` | Contract only |
| `mvn verify -DskipComponentTests` | Unit and contract |
| Any command with `-DskipTests` | None |

Where the build has a coverage gate (JaCoCo's `check`), any command that runs only some of the tests fails the gate. Add `-Djacoco.skip=true` to those; the full build keeps the gate.

Component and contract tests are on by default, so a pipeline's existing `mvn clean install` picks them up with no change. Decided by the team. For a quick local build, add `-DskipITs`.

Before opening the PR, check that the split does not slow anyone down. These were checked on five apps the trials produced, Maven and Gradle:

- `mvn test` (or `gradle test`) runs only unit tests and never starts the app: no component or contract report is written, and the log has no "Started ... in ... seconds" line from those tests.
- In the full build the app starts once in the component run, however many scenarios there are, and at most once in the contract run (consumer tests never start it; a provider test does). A second start in the same run means another Spring test with different settings shares the run, such as a JUnit `@SpringBootTest` class tagged `component` with its own properties or mocks, or something marked `@DirtiesContext`. Remove the cause; each extra start costs the whole start-up time again. (A `@MockitoBean` on the Cucumber configuration class does not cause one: Cucumber has a single configuration class, and the mock is reset for each scenario.)
- Nothing in the test code uses a fixed port. The harness takes a free port for the app and every stand-in, so two builds can run on one agent at once.
- The component scenarios pass when their order changes. Cucumber's runner ignores `cucumber.execution.order`, so to check, reverse the scenarios in a feature file once and run it; a scenario that fails then depends on one before it.
- An existing `@SpringBootTest`, usually a lone context-loads test, sitting in the unit run starts the whole app on every `mvn test`. It is the team's test, so leave it, and suggest in the PR that they remove it, since the component run now proves the app starts.

While working on one scenario, run just that one: `mvn verify -DskipUnitTests -DskipContractTests '-Dcucumber.filter.name=.*gold member.*'` (Gradle: `gradle componentTest '-Dcucumber.filter.name=.*gold member.*'`; the example build files pass `cucumber.*` settings on to the test JVM, which Gradle does not do by itself). The pattern has to match the whole scenario name, so keep the `.*` at both ends; a bare phrase matches nothing. The others are reported as skipped. `-Dcucumber.filter.tags=@wip` works the same way for a tag. `cucumber.execution.order` has no effect with this runner; scenarios run in file order.

Things to know:

- Add the whole block even when only one stage is being added. An execution with no tests of its kind does nothing, and the next stage then needs no build change. It goes in the first PR that adds tests; a PR that only adds reporting for tests the build already runs leaves the build alone. Say in that PR that the split for all three types is included and why, and record in the app's notes which PR added it.
- These settings replace a `skipTests` the parent sets at plugin level. An execution the parent defines under another id keeps its own settings, so check them as below.
- The `default` execution with `<phase>none</phase>` matters. Spring Boot's parent POM gives failsafe an execution that runs every `*IT` class whatever its tag; left on, tagged tests run a second time and land in `target/failsafe-reports`.
- If the app inherits from a company parent POM, run `mvn help:effective-pom` and look for every surefire and failsafe execution. Give each inherited failsafe execution `<phase>none</phase>` as well, and after a build confirm that `target/failsafe-reports` is empty. Without Spring Boot's parent, set failsafe's `classesDirectory` to `${project.build.outputDirectory}` (see the example pom), give both plugins explicit versions of at least 2.22.2, and check a module with only JUnit 4 has the vintage engine.
- Settings the app gives surefire, such as `argLine`, `systemPropertyVariables` or `environmentVariables`, do not reach failsafe. Copy them to the component and contract executions, and use `@{argLine}` if JaCoCo is present so it measures those runs too. If contract §4 sets a coverage bar, check it again after the split.
- A failing component or contract test fails the build at `verify`, and all three folders are still written, so results can be uploaded on failure. A failing unit test stops the build at `test`, before the other two run.
- If the app already has untagged `*IT` classes, tag them by what they are. Do not leave them to fall into whichever execution matches. Existing tests that are neither component nor contract, such as a `@DataJpaTest` slice test, keep running as they do today and are not uploaded under any type: leave the `default` execution switched on for them, with `<excludedGroups>component,contract</excludedGroups>` and the `Run*IT` exclude, in place of `<phase>none</phase>`.
- Build with `clean` when checking. Without it Failsafe can read a summary left by an earlier run and report failures that did not happen.
- A tag on the Cucumber runner class does nothing; the build filters on the scenarios' own tags. A feature file without `@component` makes the runner fail with "did not discover any tests", which is the intended warning.
- Without the `Run*IT` exclude, the contract run writes an empty report for the Cucumber runner into the contract folder.

### Gradle

For a build written in Kotlin (`build.gradle.kts`), use `assets/harness/build/build.gradle.kts.example`; the Groovy blocks below do not translate line for line.

```groovy
test {
    useJUnitPlatform { excludeTags 'component', 'contract' }
    exclude '**/Run*IT.class'
}

['component', 'contract'].each { type ->
    tasks.register("${type}Test", Test) {
        description = "Runs ${type} tests."
        group = 'verification'
        testClassesDirs = sourceSets.test.output.classesDirs
        classpath = sourceSets.test.runtimeClasspath
        useJUnitPlatform { includeTags type }
        shouldRunAfter test
    }
}
contractTest { exclude '**/Run*IT.class' }
check.dependsOn componentTest, contractTest
```

`gradle check` then writes:

| Type | Folder |
|---|---|
| unit | `build/test-results/test/TEST-*.xml` |
| component | `build/test-results/componentTest/TEST-*.xml` |
| contract | `build/test-results/contractTest/TEST-*.xml` |

Each type has its own task, so nothing more is needed to run one alone:

| Command | Runs |
|---|---|
| `gradle test` | Unit only |
| `gradle componentTest`, `gradle contractTest` | That type only |
| `gradle check`, `gradle build` | Everything |
| `gradle build -x componentTest` | Everything but component |
| `gradle assemble` | None |

A test task with no tests of its kind passes on Gradle 8. Gradle 9 fails such a task by default; if the app is on Gradle 9, register only the tasks that have tests, or set `failOnNoDiscoveredTests = false` on the empty one. Not run here.

If the build already applies a convention plugin that provides these tasks, use it as it is. Otherwise add them to the app's own build file.

In Gradle, declare the Cucumber versions with `testImplementation platform('io.cucumber:cucumber-bom:<version>')`. Importing that BOM through a `dependencyManagement { imports { ... } }` block stopped Spring Boot's own versions resolving when it was tried here.

## Unit

Plain JUnit 5 with Mockito and AssertJ, all included in `spring-boot-starter-test`. No Spring context and no I/O, so they run in milliseconds.

Cover the logic that can be wrong: services, domain rules, mappers, validators, and each branch that handles a failure. Test behaviour through public methods; skip getters, setters and generated code. If contract §4 sets a coverage or count bar, check it before opening the PR.

Most apps already have these and only need the upload wired.

Where the line falls. A class that builds its own HTTP client or talks to a database is exercised in the component stage, not mocked into a unit test. Unit tests are for what can be reasoned about alone: rules, calculations, mapping, validation, and what a controller or service does with each answer its collaborators can give, with those collaborators mocked.

The same honesty rules apply as for component tests. Do not write a unit test that pins down behaviour that is wrong; report the defect. An existing test that asserts nothing about the app is left in place, flagged in the PR, and does not count.

## Component

Start the whole service in-process, call it over HTTP the way a real caller would, and replace everything outside the process. Nothing inside the app is mocked: controllers, services, clients and persistence code all run for real.

The team writes component tests as Cucumber scenarios (contract §7). Install the component harness files, then write feature files and step classes on top.

A feature file, in `src/test/resources/features/component/`. The `@component` tag on the first line is required:

```gherkin
@component
Feature: Placing orders

  Scenario: Nothing is kept when billing declines the charge
    Given billing will decline the charge
    When a customer orders 2 widgets
    Then the order is refused
    And no order or receipt is kept
```

### The structure

```
component/
  RunComponentIT.java               runs every feature file under features/component
  ComponentTestConfiguration.java   starts the app once; the short list of settings this run changes
  Dependencies.java                 everything outside the app, one field and one method each
  AppClient.java                    how steps call the app (rename it after the app, such as ClaimsClient)
  ScenarioContext.java              what this scenario has done: the last answer, ids by name, the caller's token
  TheAppsOwnSettings.java           makes sure the app's real application.yml is used
  dependencies/                     one small manager per kind of dependency
  ClaimSteps.java, DocumentSteps.java, PaymentsServiceSteps.java, StoredDataSteps.java ...
```

- `Dependencies` lists everything outside the app, each with a method named after it: `dependencies.billing()`, `dependencies.s3()`, `dependencies.db()`. It is the one harness file whose content differs most from app to app.
- Each dependency has one small manager class. It sets its stand-in up, resets it before each scenario, hands steps the real client, adds a few helpers, and on a failing scenario says what it saw.
- Step classes are split by what their sentences are about: one per area of the app (claims, documents), one per dependency (what it answers in Givens, what it was sent in Thens), one for what was stored, one for the caller and the answer. A step is found by what its sentence is about.
- Step classes share what a scenario has done only through `ScenarioContext`, never through fields of another step class or static fields. It is registered once in `ComponentTestConfiguration` as a per-scenario bean (`@Bean @ScenarioScope`), never by `@Component`, which would put it into the team's other Spring tests. It has methods only: Spring hands steps a stand-in object that passes method calls to the current scenario's context, and a public field would be shared by every scenario. A third shared object, if one is ever needed, follows the same rules.
- Steps read and write the database through the app's own repositories.

What an app lists:

```java
private final ApiDependency billing = new ApiDependency("billing", "billing.base-url");
private final ApiDependency customers = new ApiDependency("customers", "customers.base-url");
private final S3Dependency s3 = new S3Dependency();
private final PostgresDependency db = new PostgresDependency();
```

A step class is a plain class in the same package as `ComponentTestConfiguration`, or a package below it; the runner's glue setting covers both. Spring fills in its `@Autowired` fields: `Dependencies`, the `AppClient`, the `ScenarioContext`, and any of the app's own beans. Two of them, one Given and Then about a dependency, one When and Then about the app:

```java
public class BillingSteps {

    @Autowired private Dependencies dependencies;

    @Given("billing will decline the charge")
    public void billingWillDeclineTheCharge() {
        dependencies.billing().server().stubFor(post("/charges").willReturn(status(402)));   // the real tool
    }

    @Given("billing is down")
    public void billingIsDown() {
        dependencies.billing().isDown();                                                     // a helper
    }
}

public class OrderSteps {

    @Autowired private OrdersClient app;
    @Autowired private ScenarioContext context;
    @Autowired private Dependencies dependencies;
    @Autowired private OrderRepository orders;

    @When("a customer orders {int} widgets")
    public void aCustomerOrdersWidgets(int quantity) {
        app.post("/orders", Map.of("customerRef", "acc-1", "quantity", quantity));          // the answer goes into the context
    }

    @Then("the order is refused")
    public void theOrderIsRefused() {
        assertThat(context.status()).isEqualTo(422);
    }

    @Then("no order or receipt is kept")
    public void noOrderOrReceiptIsKept() {
        assertThat(orders.count()).isZero();                                                 // the app's repository
        assertThat(dependencies.s3().keys("example-receipts")).isEmpty();                       // a helper
    }
}
```

Read answers as JSON (`context.json()`), not as the app's own classes, so a scenario checks what a caller really receives. Name things a scenario creates and look them up by name: `context.remember("claim A", id)`, then `context.id("claim A")`.

What ships in the harness:

| Manager | Stands in for | Real tool | Helpers |
|---|---|---|---|
| `ApiDependency` | An HTTP service, one WireMock server each | `.server()` | `isDown` (connection dropped), `isUnavailable` (503), `isSlow`, `answersInOrder`, `received` (then `times()`, `json()` for the latest call, `allJson()` for every call), `receivedNothing` |
| `S3Dependency` | S3, in memory | `.client()`, a normal `S3Client` | `keys`, `isDown` |
| `PostgresDependency` | PostgreSQL, a real one in the test's JVM | `.jdbc()`, for a table with no repository | none |
| `SqlDatabaseDependency` | Any other relational database, by H2 imitating it | `.jdbc()` | none |
| `component-optional/` | Kafka, SQS (`boot2/` for Spring Cloud AWS 2), JMS, MongoDB, Redis, a JWT login service, the clock | the real clients | `send`, `published`, `nothingPublished`; signed tokens; `moveOn` |

The database managers empty every table before each scenario, except the migration history and the lookup tables named in the constructor, and empty Spring's caches. They do not reach an app that builds its own `DataSource`, has several datasources, or uses R2DBC: write that app's manager by hand in the same shape.

The harness is a starting point. Keep the structure and let the app decide the rest:

- Add or drop helpers as the scenarios need them. A helper earns its place when it replaces several lines most scenarios would repeat.
- A dependency the harness does not have (DynamoDB, Elasticsearch, a store with no stand-in here) gets a manager class in the same shape, and a method on `Dependencies` named after it. Look first for a server that runs in the test's JVM or ships inside a jar on Maven Central, as the MongoDB and Redis stand-ins do: builds can fetch from the company's Maven mirror but usually nothing else, and there is no Docker. Only if there is none, replace the app's client bean with an in-memory version of the few calls the app makes, and say in the PR what that leaves untested.
- Say in the PR what was added, so it can be copied back into the harness after the pilot.

### Rules

- Everything runs inside the test's own JVM. The build servers cannot run Docker unless contract §5 records that they can, so no Testcontainers.
- Use a real, well-known stand-in where one runs in-process: WireMock for HTTP, a real PostgreSQL (zonky) for PostgreSQL, H2 for other relational databases, embedded Kafka, ElasticMQ for SQS, embedded Artemis for JMS. Write a small in-memory one only where there is none, as with S3.
- Give steps the real client. Do not build a vocabulary of our own on top of it.
- Do not replace the app's own beans with Mockito mocks. A scenario that mocks the app's billing client no longer tests the client.
- Component tests check what the app does. Whether the real S3 or the real database behaves as expected is checked after deploy, so do not chase a faithful replica here.
- An operation with optional filters or modes gets a scenario for each one on its own and for the combinations the code handles separately, each with data the filter should leave out. A list checked with one filter at a time misses the filter that is ignored when another is given.
- A Then step checks every value in the answer that the app worked out or passed on, including ones it only echoes from the request. A field nobody checks can be wrong in production with every scenario green.
- Step wording follows the same matching rules as the post-deploy steps ("Reuse step wording", under Post-deploy): no When and Then that share a sentence, and no fixed sentence that a `{word}` pattern also matches.
- Scenarios run one at a time. The stand-ins are shared and reset between scenarios, so do not switch on Cucumber or JUnit parallel execution for the component run.
- Never change security settings under `src/main` to make a component test pass. A secured app is tested with real signed tokens from `LoginDependency`.
- Where a stand-in cannot do what the app needs (a native query H2 rejects, a presigned URL), leave that scenario out and record the gap in the PR and the matrix notes. Where the stand-in is not the production product (Artemis standing in for IBM MQ, ElasticMQ for SQS), say in the PR which broker behaviour the scenarios therefore do not cover. Do not change production code to suit the stand-in.

### Things already worked out

These cost time to find and are built into the harness. Keep them when changing it.

- Everything is created once and never restarted. Spring reuses one application context, and that context remembers each fake API's port.
- The WireMock servers switch off plain-text HTTP/2. With it on, calls from Spring's `RestClient` fail with "EOF reached while reading" or "Received RST_STREAM".
- A scenario fails if the app called an API that was given no answer. Without this, a forgotten Given can pass for the wrong reason.
- The in-memory S3 takes the place of the app's own `S3Client` bean, so the real one is never built and the tests need no AWS region or credentials. If the app builds its client inside a class, make it a bean; that is a legitimate small production change, and the PR says so.
- The database is emptied before each scenario, not rolled back. The app handles each request on its own thread, outside the test's transaction.
- On H2 (an app whose database is not PostgreSQL), if the migrations fail, switch them off for component tests and let Hibernate create the schema. List in the PR, as a follow-up with an owner, that migrations are not covered.
- Waiting for something the app does on another thread (a message handled, a job finished) uses Awaitility, never a sleep. `ComponentTestConfiguration` makes Awaitility poll on the step's own thread, because the scenario's context belongs to that thread; without it every such wait fails with "Scope 'cucumber-glue' is not active".
- A scenario that needs time to pass uses `ClockDependency`: the app takes its time from a `Clock` bean, which is a small legitimate production change where it does not already, and jobs run by a step calling the job bean, with its cron set to `-`. Anything the app stamps without that bean, such as `@PrePersist` or JPA auditing setting `Instant.now()`, the database's `now()` and JWT expiry, does not follow the clock: for "a draft created 31 days ago", write that date into the stored row in the Given step instead of moving the clock.
- When a scenario fails, the report shows what each dependency saw: the requests each HTTP fake received, what the app published, the last answer. Read that before re-running anything.
- The app must take each dependency's address from configuration. Moving a hardcoded address to a property is a legitimate small production change.

### Build and coverage

Dependencies, all test scope:

- `cucumber-java`, `cucumber-spring`, `cucumber-junit-platform-engine` and `junit-platform-suite`, with versions from `cucumber-bom` (7.20.1 was used here; Spring Boot does not manage Cucumber).
- `org.wiremock:wiremock-standalone` with an explicit version (3.13.2 was used here).
- `com.h2database:h2` for an app with a relational database. Spring Boot manages its version.

If the app already has plain JUnit component tests, keep them. Tag them `component` and they are reported in the same folder alongside the scenarios. An older test that starts the whole app but fakes nothing, or one written in JUnit 4, is left where it is; say in the PR that it is still counted with the unit tests, and let the team decide.

Work that is not started over HTTP:

- A message listener: the When step puts the message on the stand-in broker with `send`, and the app's own listener picks it up. Only for a broker with no stand-in (RabbitMQ, for one), call the listener bean with the message.
- A schedule: switch the schedule off for the tests (most apps take the cron expression from a property; `-` disables it), and have the When step call the method the scheduler calls, on the app's own bean.
- If that method or its class is not visible from the test's package, put a small helper in the test tree in the bean's own package, and call it from the step. Do not widen anything in production code for the test:

  ```java
  package com.example.statements;   // the bean's package, under src/test/java

  public final class StatementJobRunner {
      public static void run(ApplicationContext app) {
          app.getBean(StatementJob.class).runMonthly();
      }
  }
  ```
- Where the app has been given a trigger operation (see the post-deploy section), the When step can call that.

Work that finishes after the call returns:

- A message listener, or anything the app does in the background, has not finished when the When step returns. Wait for the outcome in the Then step, with Awaitility, for a few seconds at most. Never sleep for a fixed time.
- A topic or queue cannot be emptied while the app is reading it. Give each scenario its own identifiers, and wait for that scenario's own outcome before it ends, so nothing spills into the next one.
- What a framework does by default when a dependency is down, such as retrying ten times and then dropping the message, is not behaviour the team chose. Do not write a scenario that asserts it. Ask whether it is intended, and report it if not.
- Messaging (Kafka, SQS, JMS), whether the app consumes, produces or both. Each has a stand-in in `component-optional/`, with `Waiting.java` copied alongside: `KafkaDependency` (an embedded Kafka broker), `SqsDependency` (ElasticMQ, an in-memory SQS) and `JmsDependency` (embedded Artemis, in the test's JVM). They keep the app's own listener container factories, with their concurrency, error handlers, acknowledgement modes and dead-letter set-up, and replace only the connection underneath: Kafka's address goes into `spring.kafka.bootstrap-servers` and, where the app builds its own consumer factory, into the app's own property (`.addressAlsoIn("shipments.kafka.brokers")`); SQS replaces the app's `SqsAsyncClient` bean; JMS replaces the app's `ConnectionFactory` bean, whichever broker it is for in production. The same helpers on all three: a When step puts a message where the app listens with `send(destination, body)` (Kafka also `send(topic, key, body)`), and the app's real listener handles it; a Then step checks what the app sent with `published(destination, count)` (Kafka also `publishedWithKey`) or `nothingPublished(destination)`, which waits for the app to go idle first. A message the app cannot handle is followed to where the app's error handling really sends it, such as the dead-letter topic or queue. Before each scenario each stand-in waits for the app to finish what the last one started, then empties its queues (Kafka topics cannot be emptied, so it reads only what arrived after the scenario began); checked with scenarios that leave messages running and the next scenario seeing none, in both orders. The app's real broker addresses are never contacted. Create each queue with the attributes the app relies on in production (dead-letter redrive, FIFO), given in the stand-in's constructor. Run on Spring Boot 3.4 with Spring Kafka 3.3, Spring Cloud AWS 3.3 and Artemis 2.37; and on Spring Boot 2.7 (javax JMS, Spring Cloud AWS 2.4 on AWS SDK v1, Kafka with a ZooKeeper broker): there, Kafka and JMS take the changes marked `OLDER` in their files, and SQS uses `component-optional/boot2/SqsDependency.java` in place of the other. SQS FIFO queues (a name ending in `.fifo`) ran on Spring Cloud AWS 3.2: ordering within a message group is kept, so a scenario can send two changes for the same thing back to back and check which one wins.
- MongoDB and Redis: `MongoDependency` (mongo-java-server, a MongoDB imitation in the test's JVM: no transactions, change streams or most of the aggregation pipeline) and `RedisDependency` (a real Redis 6.2 started from the binary inside the embedded-redis jar). Both come from Maven Central; neither needs Docker or a download. They replace no bean: they put their address in the app's URI or URL property. A Then step can read what the app stored with `mongo().db()` and `redis().commands()`, for example a cache entry's time to live.
- A Then step that waits for a message's effect, such as a row the listener writes, uses `Waiting.until` with a description of what it waits for; never a fixed sleep.

When the app does not fit the pattern:

- The app handles something wrongly, such as turning a neighbour's failure into an unhandled error. Do not write a scenario that asserts the wrong behaviour. Leave it out, describe the defect in the PR, and offer the fix as a separate change.
- One defect spoils many scenarios, such as every error answered 403 because the security rules end with `anyRequest().denyAll()`, which also blocks Spring's `/error` page. Keep the checks that are right (nothing stored, nobody called), check the status only as far as the defect allows (a 4xx), list each loosened step in the PR next to the defect, and tighten them when it is fixed.
- A request fails part-way, after something has already happened that is not undone, such as a charge taken before a later step fails. That is a defect, not behaviour to pin down in a scenario. Leave it out and report it.
- A client has no timeout, so a slow neighbour cannot be shown to be handled. Leave that scenario out and say so in the PR; the missing timeout is worth reporting too.
- A scenario passes on some runs and fails on others. Do not re-run it until it passes, and do not loosen it. It is usually telling the truth: a slow-neighbour scenario failed one run in several here because the sample app's HTTP client reported a timeout as a different exception on that run, which the app did not catch. Find the cause, and report it as a defect if it is in the app.
- The app keeps state in its own memory. The harness cannot reset that between scenarios, so give each scenario its own identifiers and assert on what that scenario created, never on totals.

For each inbound endpoint, message listener or scheduled job, write scenarios for:

- the main success path, asserting on the response, on what the app told its dependencies, and on what can be read back afterwards;
- each failure a caller can see: invalid input, not found, a dependency refusing, a dependency being down or slow;
- that a rejected request has no side effects (nothing charged, nothing saved).
- for a message listener, what real brokers do: the same message delivered twice (the second changes nothing), and two messages that can arrive in either order, including ones on different channels, such as an acknowledgement over JMS arriving after a Kafka event that already finished the work;
- for each error a neighbour can answer (a 400, a 404, a 500), not only the one the app expects, what the caller is told;
- for what the app sends, the attributes the broker acts on, not only the body: a FIFO message's group and deduplication ids (two messages with the same deduplication id within five minutes are dropped, so check a value that repeats, such as a price going back to what it was), and a Kafka key.

## Contract

Contract tests use Pact, with PactFlow as the broker. Do not add Spring Cloud Contract. If an app already has Spring Cloud Contract tests, leave them in place and tell the user.

Two separate things can happen with a contract test's output:

1. Pacts and verification results are published to PactFlow. This is what protects the two teams from breaking each other, so it always happens.
2. The contract-tagged test results are uploaded to the results service under a contract type, if the results service has one.

Which of these the dashboard credits is recorded in contract §2. If the credit source is PactFlow, skip the results-service upload unless the reference app does it; if it is the results service, still publish to PactFlow, because tests that never reach the broker protect nobody.

Work out the app's role first:

- Consumer: it calls another service. Write a consumer test for every call it makes.
- Provider: other apps call it. Verify every pact its consumers have published.
- Both: most services. Neither: mark the stage `N/A?` and ask.

Everything about PactFlow itself (URL, token credential, application names, how versions and branches are set, how publishing is done) comes from contract §6. Where an app shows contract credit, its build plugin settings and its publish stage are the example: copy both. Whether credit needs only published pacts or a provider's verification as well is part of the credit bar; ask if the example does not settle it. Copy it from the reference app; do not invent names.

### Consumer side

This example ran here: the test passed and wrote `target/pacts/orders-service-billing-service.json`.

```java
@Tag("contract")
@ExtendWith(PactConsumerTestExt.class)
@PactTestFor(providerName = "billing-service")
class BillingClientPactTest {

    @Pact(consumer = "orders-service")
    V4Pact chargeIsAccepted(PactDslWithProvider builder) {
        return builder
                .given("customer acc-1 can be charged")
                .uponReceiving("a charge for an order")
                .method("POST")
                .path("/charges")
                .matchHeader("Content-Type", "application/json.*", "application/json")
                .body(new PactDslJsonBody()
                        .stringType("customerRef", "acc-1")
                        .integerType("amountPence", 1998))
                .willRespondWith()
                .status(201)
                .matchHeader("Content-Type", "application/json.*", "application/json")
                .body(new PactDslJsonBody()
                        .stringType("chargeId", "ch-123")
                        .stringValue("status", "ACCEPTED"))
                .toPact(V4Pact.class);
    }

    @Test
    @PactTestFor(pactMethod = "chargeIsAccepted")
    void chargesTheCustomer(MockServer billing) {
        BillingClient client = new BillingClient(billing.getUrl());

        BillingClient.Charge charge = client.charge("acc-1", 1998);

        assertThat(charge.status()).isEqualTo("ACCEPTED");
    }
}
```

- The test calls the app's real client class, pointed at Pact's mock server. That is the point: it proves the code that makes the call, and records what that code needs.
- Match `Content-Type` with a pattern, as shown. Without it Pact expects exactly `application/json; charset=UTF-8`, and a request from Spring's `RestClient` (plain `application/json`) fails to match.
- Use type matchers (`stringType`, `integerType`) for values that vary, and exact values (`stringValue`) only where the consumer's code depends on that exact value.
- Include only the fields the consumer reads. Every extra field is something the provider can no longer change freely.
- Pact files are written to `target/pacts/` (Maven) or `build/pacts/` (Gradle). The pipeline publishes them to PactFlow on every build, with the branch and the commit as the version, so a provider can verify a change before it merges. Developers' machines do not publish.

### Provider side

This example ran here against a pact file in `src/test/resources/pacts`. Renaming a response field in the app made the build fail with "Actual map is missing the following keys: status".

```java
@Tag("contract")
@Provider("orders-service")
@PactBroker
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class OrdersProviderPactTest {

    @LocalServerPort
    int port;

    @Autowired
    OrderStore orders;

    @BeforeEach
    void pointPactAtTheRunningApp(PactVerificationContext context) {
        orders.clear();
        context.setTarget(new HttpTestTarget("localhost", port));
    }

    @TestTemplate
    @ExtendWith(PactVerificationInvocationContextProvider.class)
    void verifyEachInteraction(PactVerificationContext context) {
        context.verifyInteraction();
    }

    @State("order 42 exists")
    void order42Exists() {
        orders.save(new Order("42", "acc-1", "PLACED"));
    }
}
```

- The run here used `@PactFolder("pacts")` in place of `@PactBroker`, because there was no PactFlow to reach. `@PactBroker` and the settings below come from Pact's documentation and were not run against PactFlow; confirm them against the reference app's pipeline.
  - Broker location and token: system properties `pactbroker.url` and `pactbroker.auth.token`, supplied from a Jenkins credential.
  - Publishing results back: `pact.verifier.publishResults=true` with `pact.provider.version` set to the commit and `pact.provider.branch` to the branch, in the pipeline only.
  - Which pacts to verify: the shipped file selects the consumers' main branch, what is deployed or released, and a matching branch, and turns on pending pacts. Without selectors it verifies every consumer branch, so one team's unfinished work breaks the other's build.
  - The shipped test runs only when `pactbroker.url` is set, so a build without a broker, such as a developer's or a pull request build without the token, skips it rather than failing.
  - On Gradle, `-D` options do not reach the test JVM by themselves; the shipped build files pass on every `pact` and `pactbroker` property.
- Every provider state named in a pact needs a `@State` method that puts the app into that state, and removes what it created afterwards (`action = StateChangeAction.TEARDOWN`), so states do not leak into each other. Fake the app's own downstream dependencies the same way the component tests do.
- If a consumer's pact asks for an endpoint or field the app does not have, the two teams disagree about the API. Do not add it to the app to make verification pass, and do not ship a provider test that will fail: list the mismatches, name the consumer team, and mark the cell `BLOCKED` until they agree.
- If nobody knows who this app's consumers are, do not install the provider test: it would have nothing to verify. Write the consumer side if the app has one, and ask who consumes this app.
- If no consumer has published a pact yet, there is nothing to verify. Do not paper over that so the test passes: a provider test that verifies nothing has not earned contract credit. Mark the cell `N/A?` or `BLOCKED` and name the consumer team that needs to publish.
- If a consumer has published but PactFlow cannot be reached from where you work, the pact still decides what the test needs: every provider state in it needs a `@State` method. Ask the consumer team (or anyone with PactFlow access) for the pact file, or take it from the consumer's repo if you have it under `target/pacts/`. Verify against it locally with `@PactFolder`, then ship the shipped test (it reads PactFlow in the pipeline). Until you have the file, do not guess the states: build the branch with the test, pipeline wiring and an empty state list, hold it, mark the cell `BLOCKED`, and name the consumer team and the file you need.

### Both sides

- Where the tests go: the provider test in `<base package>/contract/`. A consumer test goes there too if the client class it exercises is public; if the client is package-private, put the test in the client's own package under `src/test/java`. Do not change production visibility for a test.
- If no reference app uses Pact, there is nothing to copy the names, the version or the publish step from. Name each application as the dashboard does, which is normally its repo name, and say in the PR that the names are unconfirmed. PactFlow creates an application the first time a name is published, so a wrong name leaves a stray entry in a shared account: have the names confirmed by PactFlow's owner before publishing is switched on. Use the newest Pact that suits the app's Java version (check its release notes for the minimum Java), record it in contract §6, and ship the tests without a publish step, as SKILL.md describes under "Start here". Settings that are not reporting, such as `pact_do_not_track`, can still go in.

- Dependencies, test scope, same version for both: `au.com.dius.pact.consumer:junit5` and `au.com.dius.pact.provider:junit5`. Spring Boot does not manage the version, so set it explicitly to the one the reference app uses (4.6.21 was used here).
- Tag both classes `contract` so their results land in the contract report folder.
- Set `pact_do_not_track=true` in the pipeline environment. Pact otherwise sends anonymous usage data to Google Analytics on each run, which is blocked or unwanted on most company networks.
- A contract is an agreement between two teams. Name the counterpart app and team in the PR description, and list "publish pacts" or "verify our pact" as a hand-off for them.
- If contract §6 says the team uses PactFlow's bi-directional mode, the provider publishes its OpenAPI document and evidence that the app conforms to it, in place of the provider test above; consumers still publish pacts. Ask which mode is used before installing the provider test, and follow the reference app for the publish step.
- Two things that keep pacts useful are set up in PactFlow and the deploy pipeline, not in the app: a webhook that runs the provider's verification when a consumer publishes a changed pact, and `can-i-deploy` before each deploy with `record-deployment` after it. Where the reference app does neither, list them as hand-offs for PactFlow's owner. Do not add a `can-i-deploy` gate on your own: it can block another team's deploys.

## Post-deploy (acceptance and e2e)

Acceptance and e2e tests are separate sets of scenarios. The team's standard does not accept the same tests under both types (contract §7), so no scenario counts for both.

They share a module, a harness and step classes, because they need the same things: a deployed service, its address and its credentials. They are kept apart by folder and told apart by shape:

| Type | Feature files in | Shape of a scenario | Report |
|---|---|---|---|
| Acceptance | `features/acceptance/` | One behaviour: exactly one action (one When step, with no And or But after it) and what it leads to | `target/cucumber-reports/acceptance.xml` |
| E2E | `features/e2e/` | A journey: two or more actions in a row on the same thing, each using what the one before produced | `target/cucumber-reports/e2e.xml` |

Each has its own runner class, pipeline stage and upload. Both run against the same environment (contract §5), and every When and Then step calls only the app the test belongs to. The one exception is setup: a Given step may ask the service that owns some data to create it, as described in the data procedure below. A scenario of either type may depend on a real neighbour; that is not what separates them.

What to write:

- Acceptance: the clear flows, and no more. For each operation the app offers (an endpoint, or a message it handles), write its main success case. Add a refusal only where callers rely on it, such as "an order that does not exist cannot be found"; that is rarely more than one per operation. Do not list every validation rule or edge case here: those belong in unit and component tests, which run faster and can cover them fully. As a guide, one or two scenarios per operation, each with one action.
- E2E: for each kind of thing the app manages, one journey through its life in the order a real caller would do it: create it, read it back, change or cancel it, read it again. Add a second journey only for a rule that matters and spans operations, such as "a cancelled order cannot be changed". Do not write a journey for every combination. Each later action must use something an earlier one produced, such as an identifier or a state. Two unrelated requests in one scenario are not a journey.
- Every app ends up with an e2e test, by the first of these that applies:
  1. Its operations chain, meaning two or more act on the same thing: a journey. This is the normal case.
  2. They do not chain, because the app has one operation or only unrelated ones: a single-action e2e scenario, tagged `@single-action`. It is built like an acceptance scenario but is a different test, as described below.
  3. Neither can be written yet: the harness's e2e smoke scenario, provided the app's health endpoint reports on something outside the app.
  4. The app has no way in over HTTP: a trigger operation, where `own_app_changes` allows one and the app's API is secured, makes cases 1 or 2 possible. Do this before settling for case 5.
  5. None of these can pass: mark e2e `N/A?` with the reason and ask the user how the standard treats it.

  Do not pad a journey out of repeated or unrelated calls to avoid case 2.

  A journey that waits on test data does not leave e2e empty meanwhile: ship a `@single-action` scenario that needs no data and say in the PR that the journey follows.
- Every action in a journey is followed by a check of what that action did, not only the last one.
- A suite with refusals and no success case is thin. Ship it if that is all that can pass today, and record it as thin, the same as `smoke only`.
- Where the API is secured, acceptance includes one call with no token (`postWithoutToken`) being turned away. A wrong-scope case is added where the pipeline can supply such a token.
- Check values the app worked out or passed on. A check that a field is present, or that pins a placeholder the app hardcodes, passes when the app is wrong.

A `@single-action` e2e scenario has to earn its place:

- It must not repeat an acceptance scenario. Use a different case, not the same one reworded.
- It must check the part of the answer that only comes out right if the app's real dependency did its part: the data that came from the other service or the database, not just that a response arrived.
- Use it where no journey exists, saying in the PR why the app's operations do not chain, or while a journey waits on test data, saying what it waits on. A refusal from the real dependency counts as its part of the answer, for example an unknown customer turned away because the real customer service does not know it.

For an app whose one operation gives a quote using prices from a pricing service:

```gherkin
# features/acceptance/quotes.feature
Scenario: A quote is given for a product
  When a quote is requested for 2 of "WIDGET-1"
  Then a quote is returned

# features/e2e/quotes_use_real_prices.feature
@single-action
Scenario: The quote uses the price the pricing service holds
  Given the price the pricing service holds for "GADGET-2"
  When a quote is requested for 3 of "GADGET-2"
  Then the quote total is 3 times that price
```

The repo scan checks the shape. It counts the actions in each post-deploy scenario and lists under `misfiled` any acceptance scenario without exactly one, and any e2e scenario with fewer than two. Two kinds of e2e scenario are allowed without being a journey, and the scan reports each separately so they stay visible: the harness's smoke scenario, and scenarios tagged `@single-action`. An untagged single-action scenario in the e2e folder is misfiled. It lists under `duplicated_in_both` any scenario whose steps appear in both folders. Both lists must be empty before a PR is opened.

This ran here against a deployed sample app: four single-action acceptance scenarios and one four-action journey passed, each run executing only its own folder. A journey copied into the acceptance folder and a single check filed under e2e were both flagged by the scan.

Starting a flow at another app's front door and following it through is a different, fuller kind of e2e test. It needs knowledge of the flows and access to other apps, so it is not part of this rollout.

Getting credited quickly, without faking anything:

1. Install the harness. Each folder ships one smoke scenario, and neither needs test data. The acceptance one works for any app with a health endpoint. The e2e one works only where that endpoint reports on something outside the app; see "About the smoke scenarios" before relying on it.
2. Write the first journey. The cheapest ones need no setup. Where the app has a list or search operation and a detail operation, find an existing record through the first and fetch it through the second. Or create something through the app and read it back.
3. Add an acceptance scenario for each operation's main success case, starting with reads, which need no setup.
4. Add the scenarios and journeys that need data from another service last, using the data procedure below.

An app whose post-deploy suites are only the smoke scenarios is credited but thin. Record `smoke only` in the matrix Notes so the gap stays visible, and keep working down the list.

About the smoke scenarios:

- They read Spring Boot's health endpoint (`/actuator/health`, or `health.path` in the environment file).
- The acceptance one passes when the deployed app reports itself up.
- The e2e one checks that everything the app's health endpoint reports on outside the app is up. Spring Boot reports on a database, and on brokers and caches it has built-in checks for, without any code. It does not report on neighbouring HTTP services unless the app has its own health check for them.
- The e2e one ignores the checks Spring Boot always includes (disk space, ping, SSL, liveness, readiness), because those pass with every neighbour down. If nothing else is reported, it fails and says so. Do not ship it failing, and do not weaken it so that it passes. Either delete `features/e2e/smoke.feature` and make the app's first e2e scenario a real one, or give the app a health check for a real dependency. That is a production change of the report kind (see "Adding an operation to the app under test"), goes in its own PR, and counts only once deployed.
- If the app already shows its health components to every caller (`show-components=always`), do not change it in this work; mention it in the PR and suggest `when-authorized`.
- If the endpoint hides its components, which is Spring Boot's default, the e2e one fails and says which setting shows them: `management.endpoint.health.show-components=when-authorized`, so only a caller with a token sees them. The smoke steps send the token when the pipeline passes one. Never show them to every caller. Look at what the app's health endpoint shows during Check. Showing components is a production configuration change with the same two choices as above.
- An app with no health endpoint at all fails both. Adding one is a production change of the report kind, in its own PR. Until then write real scenarios, delete the smoke features and set `health.path=none` in each environment file, so the check before the run asks only that the app answers.
- A health check for a neighbouring HTTP service needs that service's own health address. Find it in the neighbour's repo or documentation, or ask; do not guess it.
- An app whose e2e waits on a decision, such as how its API is to be secured before a trigger operation can be built, is recorded as blocked on that decision, with who decides. `N/A?` is for a stage that may not apply at all.
- A new health check for a dependency goes in its own health group, never in liveness or readiness, so a neighbour's outage does not get this app restarted or taken out of the load balancer.
- On an app whose API is not otherwise secured there is no "authorised" caller, so showing components waits for the security decision, as any new endpoint does. Until then its e2e starts from a real scenario.
- Both runners use `clean`, so running one after the other in a local dry run deletes the first report. Copy it aside first.
- A local dry run needs stand-ins that behave like the real neighbours in the ways the app notices: the same paths, status codes and content type. A stand-in that forgets the JSON content type makes the app fail in a way that looks like an app defect. Where a stand-in would take real work, such as a login service for a secured app or a database the app cannot run without, skip the dry run and say so.
- A scenario that needs a record nobody has confirmed yet, such as a standing test customer, is not added to the suite on a guess. Put its text in the PR, ready to add the day the identifier is known.
- Scenarios someone else merged that break the shape rules still have to be put right, since the scan must come back clean: move or split a misfiled one, and remove a copy that sits in both folders from one of them. Do it in a commit of its own and say whose scenarios they were. Nothing is lost: the test still exists once.
- When a smoke feature is deleted, update `features/README.md` to match.
- When `features/e2e/smoke.feature` is deleted and no other e2e scenario exists yet, leave the runner in place and do not wire the e2e stage. An e2e run with nothing in it fails, which is the right signal. Git does not keep the empty folder; that is fine. Record e2e in the app's notes as tests missing, with what it waits on.
- They are two different tests, not one run twice: the same request, but the acceptance one asserts that the app is up, and the e2e one asserts that what it depends on is up.
- They ran here two ways. Against an app with a database whose health endpoint shows its components, both passed with no code added, because the endpoint reported `db`. Against an app with nothing outside it, the acceptance one passed and the e2e one failed with the explanation.

What the two have in common:

Both call the same deployed app in the same environment, where the neighbouring services are real. So neither can make a neighbour fail on demand. How the app handles a dependency refusing, timing out or being down is covered by component scenarios, where the fakes can do that.

Never create a stub from inside a post-deploy step class. A scenario that needs a fake is a component scenario.

Do not propose a second deployment of the app, an alternate test configuration, a mock server in the environment, or test-only routing in production code to isolate the acceptance tests. The team has ruled those out (contract §7). Coverage with mocked neighbours is the component stage's job.

Working out what data a scenario needs, and how to get it:

1. List what has to exist already. Read the endpoint's handler and every client call it makes. Each lookup of something this app does not own (a customer, an account, a product) is a precondition. The component scenarios are a ready-made list: every fake set up there ("the customer exists", "billing will accept the charge") is a state that has to exist for real after deploy.
2. For each precondition, find how that state can come to exist in the environment, trying these in order:
   - This app creates it through its own API. Do that in a Given step. If this app owns the data but has no operation that creates it, see "Adding an operation to the app under test" below: creating data is a write, so it is built only when `own_app_changes` is `all`.
   - The service that owns it has an API that creates it. The pipeline can pass in a separate token for each service a test needs to call (contract §5), so this route is open wherever such an API exists. Look in that service's repo (controllers, OpenAPI document) if it is readable, in its published API documentation, and in the pact between the two services. Write the Given step with a `ServiceClient` for it (shape in `PolicySteps.java`), and list two hand-offs: that service's address, as `service.NAME.url` in each environment file, and a token for that service, passed in by the stage as `NAME_TOKEN`. This is setup only: the When and Then steps still call only this app.
   - The environment already holds a suitable record. Never guess an identifier, and do not treat one found in another service's repo or data files as standing test data until its owners confirm it will stay. Ask the user or the owning team for one, record it in contract §5, and read it from the job's environment, for example `TEST_CUSTOMER_ID`. Read-only calls to a neighbour in the test environment, to see what it holds, are fine.
   - None of these. Do not fake it, and do not write to another team's database. Leave the scenario out of the post-deploy suite, make sure the behaviour is covered by a component scenario (if the component stage is still `MISSING`, record it in that cell's evidence as a scenario it must include), record the gap, and write the ask described next.
3. Write the ask so the owning team can act on it without a meeting. Name the blocked scenario and the exact state it needs, then give two options with a recommendation: normally a standing test record and its identifier, or an endpoint, with a proposed method, path and payload. If the state spans two services, such as one identifier that both must know, address the ask to both teams and say what each would do. Put it in the PR description and the matrix evidence. Do not add endpoints to another team's service. For a service in this rollout that the same team owns, draft that endpoint as a separate PR only if the user says so.
4. Remove what a scenario created, through the same APIs, in an After hook. Use unique identifiers so runs can repeat and overlap. If the app under test has no way to remove something a scenario created through it, do not add a delete endpoint for the tests. Tie each leftover to a throwaway identifier, say in the PR what each run leaves behind, and ask the user whether that is acceptable. A scenario whose leftovers stay inside this app, under throwaway identifiers, can ship while the answer is awaited, with the leftovers listed in the PR. One that leaves data in another team's service waits for that team's agreement.

What code cannot tell you: environment addresses, which records already exist, and whether an API found in a repo is deployed, reachable from where the tests run, and willing to accept the pipeline's JWT. Those come from contract §5 or from a person. If the machine running this skill cannot reach the environment, the scenarios are written without being run. Say so in the PR, and expect the first pipeline run to need a follow-up.

Other rules:

- If a new scenario fails because the deployed app is wrong, do not commit it failing and do not bend the expectation to match the bug. Leave the scenario out, describe the defect and its fix in the PR and the matrix evidence, and offer the fix as a separate change. Add the scenario once the fix is deployed.
- If a scenario needs a state that cannot be created reliably at all (a settled payment, an account that is 90 days old, a particular answer from a third party), do not run it post-deploy. Cover it as a component scenario, where the fakes make that state trivial.
- A system outside the company, such as a payment provider, may be replaced by its sandbox or a stub even in this environment. Record that in contract §5.

What post-deploy tests can reach:

That depends on who deploys the app, because the tests run from a different place on each path. Contract §5 has a column for each.

- Deployed by Spinnaker: the tests run from a separate AWS account. They can call HTTP APIs, using the JWTs the pipeline passes in, one for each service a test needs to call, and nothing else. They cannot connect to the apps' own AWS resources: no buckets, queues, topics or databases.
- Deployed by Jenkins: the tests run as stages in the app's own Jenkins pipeline. What they can reach is whatever contract §5 records for that path. Until it says more, assume APIs only.

Write a step that connects to a bucket, queue, topic or database, or add a cloud client library to the test module, only for an app whose deploy path is recorded as able to reach that resource. Otherwise everything a post-deploy test does or checks goes through an API.

The post-deploy module itself is the same on both paths: the same folders, runners, step classes and reports. What differs is how it is launched, what it can reach, and how addresses and tokens are handed to it.

When the trigger or the outcome lives in infrastructure:

Some apps are started by infrastructure (a file dropped in a bucket, a message on a topic) or leave their result there (a file written to S3, a message published). Work down this list and stop at the first that fits:

1. Check through what the app already offers. If it has an operation that reports on the thing it produced, such as a status or a download link, use that.
2. Use the environment's test-support service, if contract §5 says there is one and it covers this resource. It is called like any other service, with a `ServiceClient` and its own token. Use only what it is recorded as offering for this app; do not ask it for another team's resources.
3. Check the detail in a component scenario and keep the post-deploy test to what its API shows. A fake at the app's storage or messaging interface can show exactly what was written; post-deploy then confirms the request was accepted and completed.
4. If the result has to be proven after deploy and no operation shows it, the app needs one: see "Adding an operation to the app under test" below.
5. If the work is started only by a message, a file or a schedule, and the tests cannot reach that trigger, the app needs a way in over HTTP: a trigger operation, also below.

Keeping count of what infrastructure reach would have solved:

Whenever a scenario is left out, an operation is added to an app, or an app's post-deploy tests are limited to smoke scenarios because the tests cannot reach infrastructure, note `needs infra reach` for that app, with the resource in question: in its notes file, and in its Notes on the campaign matrix when there is one. The total across a campaign is the evidence for whether a shared test-support service in dev and test would pay for itself. Do not build or propose such a service as part of this work; it is a platform decision.

Adding an operation to the app under test:

The tests can only reach an app through its API, so sometimes the app itself needs a new operation before a test can start something, set something up or check a result. There are three kinds:

| Kind | What it is | Example |
|---|---|---|
| Report | Read-only, about something the app itself produced | `GET /reports/{id}` answering with the report's status, row count and checksum |
| Trigger | Sets off the app's own work, for an app with no other way in over HTTP | `POST /internal/statements/run`, taking what the message or schedule would have supplied |
| Create | Creates or changes data the app owns | `POST /customers` on the service that owns customers |

`own_app_changes` says how far the agent may go. People set it: it is recorded in `orientation.md` §3, and a campaign's settings can override it.

| Setting | Report | Trigger | Create |
|---|---|---|---|
| `propose` | Propose only | Propose only | Propose only |
| `read-only` | Build it | Propose only | Propose only |
| `trigger` (default) | Build it | Build it, unless the app's API is not secured: then propose | Propose only |
| `all` | Build it | Build it | Build it |

Whatever the kind and the setting:

- Only in the app the tests belong to. Never add anything to another team's service; that stays a request to them.
- First check that nothing existing will do. An operation the app already has always beats a new one.
- It needs the same token as the rest of the app's API, and the same authorisation as the app's comparable operations: the scope or role its writes require for a trigger or create operation, and the same per-record access checks its reads apply for a report. Where the app has no such checks to copy, propose rather than build. Never an open endpoint.
- It is a production change, so treat it as one. Give it its own PR, placed before the post-deploy PR that depends on it, titled as a production change and naming the operation. Include unit and component tests for it, and update the app's API documentation if it has any.
- Say in that PR why the operation exists, what uses it, and that the post-deploy tests above it cannot pass until it is deployed.
- Record it in the app's notes file.
- Never build a backdoor, at any setting: something that reads arbitrary keys, rows or messages on request, skips authentication, runs logic that exists only for tests, or resets or deletes data wholesale. If that is the only thing that would work, propose and explain.

Each setting includes the ones above it. A health check for a real dependency, and showing the health endpoint's components, count as report operations.

A report operation is read-only, changes nothing, and is present and secured the same way in every environment. It should be something a real caller, or a person supporting the app, could use.

A trigger operation, which the team has decided to allow for apps with no other way in (contract §7):

- Use it only when the app's work is started by a message, a file or a schedule, nothing over HTTP sets off the same work, and the tests cannot reach the real trigger (contract §5).
- Same code path. The endpoint hands what it receives to the same method the listener or the scheduler calls. No test-only branch, and no way round the validation the real trigger gets.
- Off in production unless the team wants it there. A configuration property switches it on, set only in the non-production environments, and the endpoint does not exist while it is off (`@ConditionalOnProperty`). If the team would rather keep it everywhere as a manual re-run, a person says so; the default is off in production.
- The app needs an HTTP stack to add it to. A Spring Boot service normally has one already. Where it does not, as with a Lambda that has no API in front of it, adding one is a larger change and often infrastructure work: propose it with its exact shape, and build it only if the user says so.
- Say in the PR what it does not exercise: the subscription and the reading of the real message. Cover those in component scenarios.
- It gets unit tests in its own PR, and a component scenario where the app already has component tests. One of those tests proves the endpoint does not exist with the property off, and one that a caller without the token is turned away; these are needed even when the app has no component stage. It does not need an acceptance scenario of its own; the journeys that use it exercise it.
- While an agreement it depends on is awaited, it can be built on a branch and held there. Do not open its PR until the agreement is in, and say in every PR that depends on it that it is blocked on that agreement and who gives it.
- If the app has no authentication today, there is no "same token" to reuse. Do not build an open endpoint, and do not design the app's security yourself: propose the operation, and ask who decides how this app's API is to be secured. Build it once that is answered.
- A triggered run does everything the real run does, including what it writes to other services. Before building, work out what one run leaves behind and where. If it writes to another team's service and cannot be undone through an API, get that team's agreement first, and list in the PR what each run leaves behind.

A create operation is built as a real one: validated and authorised like the app's other writes, and something a real caller could reasonably use. If no real caller would ever want it, it is a seeding endpoint, and the answer is a component scenario or standing test data.

When only proposing, give the operation's exact shape (method, path, response) so that agreeing to it is a one-word answer.

An app whose work cannot be started over HTTP, and which may not be given a trigger operation, has only the smoke scenarios and whatever its API does show after deploy. Note that, and make sure the component scenarios cover the processing.

Framework:

- Write post-deploy tests in Cucumber. That is the team's stated preference (contract §7): the feature files read as plain statements of what the service does, which is what reviewers and the dashboard's audience can check.
- If the reference app already has a credited post-deploy suite in a different framework, tell the user before writing more. Do not mix two frameworks without saying so.
- Write steps in business terms ("When the customer cancels the order"), not HTTP terms ("When I POST to /orders/1/cancel"). The feature file should still make sense to someone who has never seen the API.
- Step definitions use REST Assured to make the HTTP calls. It stays inside the step classes; nobody reading a feature file sees it.

Layout:

- Its own module (for example `acceptance-tests/`) or its own repo, following contract §6. It must not depend on the app's main classes; that is what keeps it honest about testing the deployed thing.
- Kept out of the normal build, because no deployed target exists there. Build it through a Maven profile or a separate Gradle task that the post-deploy Jenkins job calls.
- Which environment it runs against is chosen by `TEST_ENV`, which picks `src/test/resources/environments/<name>.properties`: the app's address, other services' addresses, standing test data, timeouts. Tokens are never in that file; they arrive from the pipeline as environment variables (`API_TOKEN` for the app, `NAME_TOKEN` for service NAME). Contract §5 records the environments and the credentials.

Tests:

- Cover the main journeys a user or calling system performs, taken from the controllers, the OpenAPI spec and the component tests. Five to fifteen scenarios is typical for one service.
- Wait for asynchronous results by polling with a timeout (Awaitility), not fixed sleeps.
- Have Cucumber write its JUnit XML report to a known folder, for the upload. It names each test after its scenario and lists the steps.

Example, as installed from the harness:

```
acceptance-tests/
  pom.xml
  src/test/resources/
    environments/qa.properties, local.properties     one per environment; addresses and test data, never tokens
    junit-platform.properties                        parallel execution, off unless switched on
    features/acceptance/  smoke.feature  ordering.feature
    features/e2e/         smoke.feature  order_lifecycle.feature
  src/test/java/com/example/orders/acceptance/
    RunAcceptanceTest.java, RunE2eTest.java
    support/
      TestEnvironment   once per run: reads the environment file; tokens from environment variables; refuses production
      RunGate           once per run, before any scenario: the environment, token expiry, the app's health
      AppClient         how steps call the app (rename it after the app, such as OrdersClient)
      ServiceClient     another service, for Given steps that create data it owns
      ScenarioContext   per scenario: the last answer and ids by name
      Cleanup           per scenario: removes what the scenario created, newest first, whether it passed or failed
      Unique            names no other scenario or run can collide with
    steps/
      SmokeSteps, AnswerSteps, OrderSteps ...      one class per area
```

How it holds together:

- Two lifetimes and nothing in between. What is read once per run (`TestEnvironment`, `Unique`) never changes after it is loaded. What belongs to a scenario (`ScenarioContext`, `Cleanup`, the clients) is made fresh for each scenario and thrown away after it. No static field ever holds a scenario's data.
- Step classes ask for what they need in their constructor, and Cucumber's own small injector (`cucumber-picocontainer`) hands every step class in a scenario the same `ScenarioContext` and `Cleanup`. There is no Spring in this module.
- Whatever a step creates gets a name from `Unique` where the step chooses the name, and its removal is registered with `Cleanup` straight after it is created, before anything is checked. So a scenario that fails half way still removes what it made, and scenarios that run at the same time, or two pipeline runs that overlap, never see each other's data (checked: 40 scenarios on 8 threads, and two overlapping runs, left nothing behind). A removal that fails makes a passing scenario fail, naming what was left.
- `RunGate` checks once, before any scenario: that the environment file says `env.allows-test-data=true`, that its name does not start with `prod`, that no token has expired or will during the run, and that the app answers its health endpoint. A wrong setup fails once with one clear message, not once per scenario.
- Scenarios run one at a time unless `junit-platform.properties` switches parallel execution on; do that only once every created name comes from `Unique`.
- Never overload a client method on `Object` and `Object...`: Java picks the wrong one silently. The clients use `post(path, body)` for a body and `postAction(path, pathParams...)` for an action with none.

`features/acceptance/ordering.feature`. One action each:

```gherkin
Feature: Ordering

  Scenario: An order is placed
    Given a customer
    When the customer orders 2 of a new product
    Then the order is placed for 2 of that product

  Scenario: A caller with no token is turned away
    When someone orders without a token
    Then they are turned away

  Scenario: An order that does not exist cannot be found
    When someone looks up an order that does not exist
    Then nothing is found
```

`features/e2e/order_lifecycle.feature`. One order, followed through four actions:

```gherkin
Feature: An order through its life

  Scenario: A customer places an order, checks it, then cancels it
    Given a customer
    When the customer orders 2 of a new product
    Then the order is placed for 2 of that product
    When the customer looks up the order
    Then it shows 2 of that product as "PLACED"
    When the customer cancels the order
    Then the order is cancelled
    When the customer looks up the order
    Then it shows 2 of that product as "CANCELLED"
```

The journey reuses the acceptance scenarios' step classes. Shared steps are fine; a shared scenario is not.

`OrderSteps.java`, part of it:

```java
public class OrderSteps {

    private final OrdersClient app;
    private final ScenarioContext context;
    private final Cleanup cleanup;
    private final TestEnvironment env;

    public OrderSteps(OrdersClient app, ScenarioContext context, Cleanup cleanup, TestEnvironment env) {
        this.app = app;
        this.context = context;
        this.cleanup = cleanup;
        this.env = env;
    }

    @When("the customer orders {int} of a new product")
    public void ordersANewProduct(int quantity) {
        String sku = Unique.name("WIDGET");
        context.remember("the product", sku);
        Response answer = app.post("/orders", Map.of("customerRef", env.data("customer"), "sku", sku, "quantity", quantity));
        if (answer.statusCode() == 201) {
            String id = answer.path("id");
            context.remember("the order", id);
            cleanup.afterwards("order " + id, () -> app.delete("/orders/{id}", id).then().statusCode(204));
        }
    }

    @When("the customer cancels the order")
    public void cancels() {
        app.postAction("/orders/{id}/cancel", context.id("the order"));
    }

    @Then("it shows {int} of that product as {string}")
    public void shows(int quantity, String status) {
        context.last().then().statusCode(200)
                .body("id", equalTo(context.id("the order")))
                .body("sku", equalTo(context.id("the product")))
                .body("quantity", equalTo(quantity))
                .body("status", equalTo(status));
    }
}
```

Notes on the example:

- The module has its own `pom.xml` and is not listed in the app's `<modules>`, so the normal build never runs it.
- Dependencies, all test scope: `cucumber-java`, `cucumber-picocontainer`, `cucumber-junit-platform-engine`, `junit-platform-suite`, `rest-assured`, `jackson-databind`, `assertj-core`, `awaitility`. Import `cucumber-bom` for the Cucumber versions and the Spring Boot BOM for the rest; the shipped `pom.xml` has them.
- Point the acceptance upload at `target/cucumber-reports/acceptance.xml` and the e2e upload at `target/cucumber-reports/e2e.xml`.
- A feature file outside the two folders never runs. Check for stray feature files before opening the PR.
- Reuse step wording across features within an app. Before writing a new step, check whether an existing one already says it. Cucumber ignores the Given, When or Then keyword when matching, so a When and a Then must not share wording, and a fixed sentence such as "the order is placed" must not also match a pattern such as "the order is {word}". In step text, `/` means "or" and `(...)` marks optional text; `{int}`, `{bigdecimal}`, `{word}` and `{string}` are built in.
- `PolicySteps.java` in the harness is an example of a Given step that creates data in another service; copy its shape, then delete or rename it.

The Jenkins job and the Spinnaker trigger are covered in `pipeline-wiring.md`.
