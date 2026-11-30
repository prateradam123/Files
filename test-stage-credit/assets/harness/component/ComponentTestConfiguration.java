// test-credit harness v2
package com.example.app.component;

import com.example.app.component.dependencies.Dependency;
import io.cucumber.java.After;
import io.cucumber.java.Before;
import io.cucumber.java.Scenario;
import io.cucumber.spring.CucumberContextConfiguration;
import io.cucumber.spring.ScenarioScope;
import org.awaitility.Awaitility;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Starts the whole app once with its dependencies replaced, and resets them around each scenario.
 * What this app depends on is listed in Dependencies, not here.
 *
 * <p>The app's own application.yml is used as in production (TheAppsOwnSettings makes sure of that), the
 * stand-ins' addresses come from Dependencies, and every other way this run differs from production is
 * listed below in @SpringBootTest(properties = {...}).
 *
 * <p>ADAPT: add a property, with a comment saying why, for each thing the app reaches for at start-up that
 * must be switched off or changed here: a config server, a scheduler's cron, a message listener the app's
 * settings leave off, a value the app requires with no default. Do not switch off Flyway or Liquibase: the
 * database is a real PostgreSQL, so the migrations run. (With the H2 class for another database, they may
 * have to be switched off.) The app's spring.jpa.hibernate.ddl-auto stays as the app has it, except in an app
 * with no migrations and ddl-auto=validate, which would find no tables: set spring.jpa.hibernate.ddl-auto=create here.
 */
@CucumberContextConfiguration
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = TheAppsOwnSettings.class)
public class ComponentTestConfiguration {

    private static final Dependencies DEPENDENCIES = new Dependencies();

    @Autowired
    private ScenarioContext context;

    static {
        // Cucumber's scenario scope belongs to the thread that runs the steps. Awaitility polls on a thread of
        // its own unless told otherwise, and a step that reads the ScenarioContext inside await() would find
        // no scenario there. Set once, for the whole run.
        Awaitility.pollInSameThread();
    }

    @DynamicPropertySource
    static void pointTheAppAtThem(DynamicPropertyRegistry registry) {
        DEPENDENCIES.all().forEach(dependency -> dependency.pointTheAppAtIt(registry));
    }

    @TestConfiguration
    static class Wiring {

        @Bean
        Dependencies dependencies() {
            return DEPENDENCIES;
        }

        /**
         * What one scenario knows. A new one for each scenario. It is registered here, with @ScenarioScope, and
         * not found by scanning: a scanned class would also reach the team's other @SpringBootTest tests.
         */
        @Bean
        @ScenarioScope
        ScenarioContext scenarioContext() {
            return new ScenarioContext();
        }

        /**
         * ADAPT: rename with the class (ClaimsClient, claimsClient). Renaming AppClient means: the file, the class,
         * this method, and the field in each step class; the compiler finds any left over. The one client for
         * every scenario; it keeps no state.
         */
        @Bean
        AppClient appClient(Environment environment, ScenarioContext scenarioContext) {
            return new AppClient(environment, scenarioContext);
        }

        @Bean
        static BeanFactoryPostProcessor inPlaceOfTheRealOnes() {
            return beans -> DEPENDENCIES.all().forEach(dependency -> dependency.replaceTheAppsBeans(beans));
        }
    }

    @Before
    public void startFromNothing() {
        DEPENDENCIES.all().forEach(Dependency::reset);
    }

    /**
     * Checks each dependency for what the scenario did not allow for. When the scenario failed, for any reason,
     * attaches what each dependency saw and what the app last answered, so the report says what happened
     * without a re-run: the calls each API received, the rows in the database, the last answers.
     */
    @After
    public void nothingUnexpectedHappened(Scenario scenario) {
        RuntimeException unexpectedRuntime = null;
        AssertionError unexpected = null;
        try {
            DEPENDENCIES.all().forEach(Dependency::check);
        } catch (AssertionError e) {
            unexpected = e;
        } catch (RuntimeException e) {
            unexpectedRuntime = e;
        }
        if (scenario.isFailed() || unexpected != null || unexpectedRuntime != null) {
            attachWhatHappened(scenario);
        }
        if (unexpected != null) {
            throw unexpected;
        }
        if (unexpectedRuntime != null) {
            throw unexpectedRuntime;
        }
    }

    private void attachWhatHappened(Scenario scenario) {
        StringBuilder report = new StringBuilder("The app, as this scenario saw it:\n").append(context.describe());
        for (Dependency dependency : DEPENDENCIES.all()) {
            String seen = dependency.describe();
            if (seen != null && !seen.isEmpty()) {
                report.append("\n\n").append(seen);
            }
        }
        scenario.attach(report.toString(), "text/plain", "what the app and its dependencies saw");
        scenario.log(report.toString());   // the console report shows log output but not attachments
    }
}
