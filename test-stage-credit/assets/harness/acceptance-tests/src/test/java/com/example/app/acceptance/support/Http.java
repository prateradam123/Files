// test-credit harness v2
package com.example.app.acceptance.support;

import io.restassured.RestAssured;
import io.restassured.builder.RequestSpecBuilder;
import io.restassured.config.HttpClientConfig;
import io.restassured.config.RestAssuredConfig;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.util.function.Supplier;

/** What AppClient, ServiceClient and the run gate share: a request specification with timeouts, and a clear failure when nothing answers. */
final class Http {

    private Http() {
    }

    /** REST Assured has no timeouts of its own, so a stuck endpoint would hang the stage. These come from the environment file. */
    static RequestSpecification spec(TestEnvironment env, String baseUrl, String tokenOrNull) {
        RestAssuredConfig config = RestAssured.config().httpClient(HttpClientConfig.httpClientConfig()
                .setParam("http.connection.timeout", env.connectTimeoutMs())
                .setParam("http.socket.timeout", env.readTimeoutMs()));
        RequestSpecBuilder builder = new RequestSpecBuilder().setBaseUri(baseUrl).setContentType(ContentType.JSON).setConfig(config);
        if (tokenOrNull != null) {
            builder.addHeader("Authorization", "Bearer " + tokenOrNull);
        }
        return builder.build();
    }

    /** Runs one call; if nothing answers (timeout, refused connection) says which call and what the limits were. */
    static Response send(TestEnvironment env, String what, Supplier<Response> call) {
        try {
            return call.get();
        } catch (Exception e) {   // a timeout or refused connection may surface as a checked exception
            Throwable root = e;
            while (root.getCause() != null) {
                root = root.getCause();
            }
            throw new IllegalStateException("No answer to " + what + " (" + root.getClass().getSimpleName() + ": " + root.getMessage()
                    + "); connect timeout " + env.connectTimeoutMs() + " ms, read timeout " + env.readTimeoutMs()
                    + " ms, both set in environments/" + env.name() + ".properties", e);
        }
    }
}
