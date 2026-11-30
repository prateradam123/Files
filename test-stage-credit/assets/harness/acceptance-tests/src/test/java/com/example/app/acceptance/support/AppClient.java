// test-credit harness v2
package com.example.app.acceptance.support;

import static io.restassured.RestAssured.given;

import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;

/**
 * The deployed app under test. Every When and Then step calls the app through this; each answer is
 * recorded in the scenario's ScenarioContext for the next step to check. It holds no scenario state itself.
 *
 * <p>ADAPT: rename this class and its file after the app, for example ClaimsClient.
 */
public class AppClient {   // ADAPT: the class name

    private final TestEnvironment env;
    private final ScenarioContext context;
    private final RequestSpecification withToken;
    private final RequestSpecification withoutToken;

    public AppClient(TestEnvironment env, ScenarioContext context) {   // ADAPT: the class name
        this.env = env;
        this.context = context;
        this.withoutToken = Http.spec(env, env.appUrl(), null);
        this.withToken = env.appNeedsToken() ? Http.spec(env, env.appUrl(), env.appToken()) : withoutToken;
    }

    public Response get(String path, Object... pathParams) {
        return record(Http.send(env, "GET " + path, () -> given().spec(withToken).get(path, pathParams)));
    }

    /** A POST with a body: post("/orders", Map.of("sku", sku)). */
    public Response post(String path, Object body) {
        return record(Http.send(env, "POST " + path, () -> given().spec(withToken).body(body).post(path)));
    }

    /** A POST with no body, such as an action on something: postAction("/orders/{id}/cancel", id). */
    public Response postAction(String path, Object... pathParams) {
        return record(Http.send(env, "POST " + path, () -> given().spec(withToken).post(path, pathParams)));
    }

    /** As a caller with no token: for checking the app turns such a caller away. */
    public Response postWithoutToken(String path, Object body) {
        return record(Http.send(env, "POST " + path, () -> given().spec(withoutToken).body(body).post(path)));
    }

    /** For cleaning up: not recorded as the last answer, so it cannot be checked by mistake. */
    public Response delete(String path, Object... pathParams) {
        return Http.send(env, "DELETE " + path, () -> given().spec(withToken).delete(path, pathParams));
    }

    private Response record(Response response) {
        context.answered(response);
        return response;
    }
}
