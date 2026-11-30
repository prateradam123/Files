// test-credit harness v2
package com.example.app.acceptance.support;

import static io.restassured.RestAssured.given;

import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;

/**
 * Another deployed service, for Given steps that create and remove data it owns:
 * {@code new ServiceClient(env, "policy")} reads service.policy.url from the environment file and the token
 * from POLICY_TOKEN. Each service has its own token; the app's token is never sent to another service.
 * Answers are not recorded in the ScenarioContext: they are not what the scenario checks.
 */
public class ServiceClient {

    private final TestEnvironment env;
    private final String name;
    private final RequestSpecification spec;

    public ServiceClient(TestEnvironment env, String name) {
        this.env = env;
        this.name = name;
        this.spec = Http.spec(env, env.serviceUrl(name), env.serviceToken(name));
    }

    public Response get(String path, Object... pathParams) {
        return Http.send(env, "GET " + name + path, () -> given().spec(spec).get(path, pathParams));
    }

    public Response post(String path, Object body) {
        return Http.send(env, "POST " + name + path, () -> given().spec(spec).body(body).post(path));
    }

    public Response postAction(String path, Object... pathParams) {
        return Http.send(env, "POST " + name + path, () -> given().spec(spec).post(path, pathParams));
    }

    public Response delete(String path, Object... pathParams) {
        return Http.send(env, "DELETE " + name + path, () -> given().spec(spec).delete(path, pathParams));
    }
}
