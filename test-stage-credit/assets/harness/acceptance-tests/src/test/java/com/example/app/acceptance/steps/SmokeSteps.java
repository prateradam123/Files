// test-credit harness v2
package com.example.app.acceptance.steps;

import com.example.app.acceptance.support.AppClient;
import com.example.app.acceptance.support.ScenarioContext;
import com.example.app.acceptance.support.TestEnvironment;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;
import io.restassured.response.Response;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Steps for the two smoke.feature files. They read the deployed app's Spring Boot health endpoint.
 *
 * <p>The path defaults to /actuator/health. Set health.path in the environment file if this app uses another.
 */
public class SmokeSteps {

    /** Health checks Spring Boot always includes. They say nothing about anything outside the app. */
    private static final Set<String> NOT_DEPENDENCIES =
            Set.of("diskSpace", "ping", "ssl", "livenessState", "readinessState", "refreshScope");

    private final AppClient app;
    private final ScenarioContext context;
    private final TestEnvironment env;

    public SmokeSteps(AppClient app, ScenarioContext context, TestEnvironment env) {
        this.app = app;
        this.context = context;
        this.env = env;
    }

    @When("the service's health is checked")
    public void theServicesHealthIsChecked() {
        if ("none".equals(env.healthPath())) {
            throw new IllegalStateException("health.path=none says this app has no health endpoint, so the smoke features"
                    + " cannot pass: delete them and update features/README.md.");
        }
        app.get(env.healthPath());
    }

    @Then("it reports that it is up")
    public void itReportsThatItIsUp() {
        Response health = context.last();
        String status = health.statusCode() == 200 || health.statusCode() == 503 ? health.jsonPath().getString("status") : null;
        if (health.statusCode() != 200 || !"UP".equals(status)) {
            throw new AssertionError("Health check answered HTTP " + health.statusCode() + " with status " + status);
        }
    }

    @Then("every dependency it reports on is up")
    public void everyDependencyItReportsOnIsUp() {
        Response health = context.last();
        Map<String, Map<String, Object>> components = health.jsonPath().getMap("components");
        if (components == null || components.isEmpty()) {
            throw new AssertionError("The health endpoint lists no components, so this check proves nothing. "
                    + "Set management.endpoint.health.show-components=when-authorized for this environment: the "
                    + "components are then shown only to a caller that sends a valid token, as this test does, "
                    + "and not to anyone who can reach the URL (do not use 'always'). "
                    + "That only helps if the app has something outside itself to report on, such as a database; "
                    + "if it has not, replace this scenario with a real e2e scenario.");
        }
        Set<String> dependencies = new TreeSet<>(components.keySet());
        dependencies.removeAll(NOT_DEPENDENCIES);
        if (dependencies.isEmpty()) {
            throw new AssertionError("The health endpoint reports on nothing outside the app (only "
                    + new TreeSet<>(components.keySet()) + "), so this check would pass with every neighbour down. "
                    + "Give the app a health check for a service or database it depends on, "
                    + "or replace this scenario with a journey.");
        }
        List<String> down = new ArrayList<>();
        for (String name : dependencies) {
            Object status = components.get(name).get("status");
            if (!"UP".equals(status)) {
                down.add(name + " is " + status);
            }
        }
        if (!down.isEmpty()) {
            throw new AssertionError("Not every dependency is up: " + String.join(", ", down));
        }
    }
}
