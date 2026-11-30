// test-credit harness v2
package com.example.app.acceptance.support;

import static io.restassured.RestAssured.given;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.cucumber.java.BeforeAll;
import io.restassured.response.Response;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Runs once before the first scenario of a run and fails the whole run, once, with one clear message,
 * instead of every scenario failing the same way:
 * <ol>
 *   <li>the environment is allowed (TestEnvironment's refusals);</li>
 *   <li>every token the pipeline passed is a JWT that is not expired and will not expire within
 *       run.max-minutes (the expiry is read, the signature is not checked);</li>
 *   <li>the app's health endpoint answers (with health.path=none, for an app that has no health endpoint,
 *       only that the app answers at all).</li>
 * </ol>
 */
public final class RunGate {

    private static final ObjectMapper JSON = new ObjectMapper();

    private RunGate() {
    }

    @BeforeAll
    public static void beforeTheFirstScenario() {
        TestEnvironment env = new TestEnvironment();
        checkTokens(env, Instant.now());
        checkHealth(env);
    }

    static void checkTokens(TestEnvironment env, Instant now) {
        Map<String, String> tokens = new LinkedHashMap<>();
        if (env.appNeedsToken()) {
            tokens.put("API_TOKEN", env.appToken());
        }
        for (String service : env.serviceNames()) {
            String variable = TestEnvironment.tokenVariable(service);
            String value = System.getenv(variable);
            if (value != null && !value.isBlank()) {   // a service the stage does not use needs no token
                tokens.put(variable, value.trim());
            }
        }
        Instant mustOutlive = now.plus(Duration.ofMinutes(env.runMaxMinutes()));
        for (Map.Entry<String, String> token : tokens.entrySet()) {
            Instant expires = expiry(token.getValue());
            if (expires == null) {
                continue;   // not a JWT, or no exp claim: nothing to check
            }
            if (!expires.isAfter(now)) {
                throw new IllegalStateException(token.getKey() + " expired at " + expires + " ("
                        + Duration.between(expires, now).toMinutes() + " minutes ago). Refusing to run: get the pipeline to pass a fresh token.");
            }
            if (!expires.isAfter(mustOutlive)) {
                throw new IllegalStateException(token.getKey() + " expires at " + expires + ", within the " + env.runMaxMinutes()
                        + " minutes (run.max-minutes) a run may take. Refusing to start a run that could fail half way: pass a token that lasts longer.");
            }
        }
    }

    /** The exp claim of a JWT, or null when the value is not a JWT or has none. */
    static Instant expiry(String token) {
        String[] parts = token.split("\\.");
        if (parts.length != 3) {
            return null;
        }
        try {
            JsonNode claims = JSON.readTree(Base64.getUrlDecoder().decode(parts[1]));
            JsonNode exp = claims.get("exp");
            return exp != null && exp.isNumber() ? Instant.ofEpochSecond(exp.asLong()) : null;
        } catch (Exception e) {
            return null;
        }
    }

    static void checkHealth(TestEnvironment env) {
        boolean noHealthEndpoint = "none".equals(env.healthPath());
        String path = noHealthEndpoint ? "/" : env.healthPath();
        String where = env.appUrl() + path;
        Response answer;
        try {
            answer = given().spec(Http.spec(env, env.appUrl(), env.appNeedsToken() ? env.appToken() : null)).get(path);
        } catch (Exception e) {   // a timeout or refused connection may surface as a checked exception
            Throwable root = e;
            while (root.getCause() != null) {
                root = root.getCause();
            }
            throw new IllegalStateException("The app is not answering at " + where + " (" + root.getClass().getSimpleName() + ": "
                    + root.getMessage() + "). Not running any scenario: check the deploy finished and environments/"
                    + env.name() + ".properties has the right app.url.", e);
        }
        int status = answer.statusCode();
        if (noHealthEndpoint) {
            return;   // any answer at all means the app is up and reachable; the scenarios check the rest
        }
        if (status == 401 || status == 403) {
            throw new IllegalStateException("The health endpoint " + where + " answered HTTP " + status
                    + ": the app did not accept API_TOKEN. Not running any scenario.");
        }
        if (status == 404) {
            throw new IllegalStateException("The health endpoint " + where + " answered HTTP 404. Set health.path in environments/"
                    + env.name() + ".properties to the app's real health path, or to none if the app has no health endpoint. Not running any scenario.");
        }
        if (status != 200 && status != 503) {   // 503 is a reachable app that says it is down: the smoke scenario reports that
            throw new IllegalStateException("The health endpoint " + where + " answered HTTP " + status + ", so the app is not serving. Not running any scenario.");
        }
    }
}
