// test-credit harness v2
package com.example.app.component;

import com.example.app.component.ScenarioContext.Answer;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.restassured.RestAssured;
import io.restassured.builder.MultiPartSpecBuilder;
import io.restassured.config.EncoderConfig;
import io.restassured.config.RestAssuredConfig;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.core.env.Environment;

/**
 * How steps call the app: over HTTP, on the port the app is listening on in this run, with REST Assured.
 * Each call is sent exactly once (a 503 or a dropped connection is not tried again, so a scenario about a
 * failing dependency reaches the app once), carries the caller's token if the scenario set one, does not
 * follow redirects, and records the answer in the ScenarioContext. Steps read the answer from there.
 *
 * <p>It holds no scenario state, so one instance serves every scenario. It is created in
 * ComponentTestConfiguration.
 *
 * <p>ADAPT: rename this class after the app (ClaimsClient, OrdersClient), and the field and bean method in
 * ComponentTestConfiguration with it, so steps read as {@code claims.post("/claims", body)}. Add a method for
 * a call the app has that none of these covers, such as another kind of body; keep one method per
 * meaning, and do not add overloads that differ only in Object versus Object...: a path once went out as the
 * body that way.
 */
public class AppClient {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final Environment environment;
    private final ScenarioContext context;

    public AppClient(Environment environment, ScenarioContext context) {
        this.environment = environment;
        this.context = context;
    }

    /** GET. A query string may be part of the path: get("/claims?status=DRAFT"). */
    public void get(String path) {
        send("GET", path, request -> request.get(path), null);
    }

    /** GET with query parameters given as a map, for values that need encoding. */
    public void getWithQuery(String path, Map<String, ?> query) {
        send("GET", path, request -> request.queryParams(query).get(path), null);
    }

    /** POST with a JSON body: a Map, a String that already is JSON, or any object Jackson can write. */
    public void post(String path, Object body) {
        String json = toJson(body);
        send("POST", path, request -> request.contentType("application/json").body(json.getBytes(java.nio.charset.StandardCharsets.UTF_8)).post(path), json);
    }

    /** POST with no body, for an action such as /claims/{id}/submit. */
    public void postAction(String path) {
        send("POST", path, request -> request.post(path), null);
    }

    /** PUT with a JSON body. */
    public void put(String path, Object body) {
        String json = toJson(body);
        send("PUT", path, request -> request.contentType("application/json").body(json.getBytes(java.nio.charset.StandardCharsets.UTF_8)).put(path), json);
    }

    /** PATCH with a JSON body. */
    public void patch(String path, Object body) {
        String json = toJson(body);
        send("PATCH", path, request -> request.contentType("application/json").body(json.getBytes(java.nio.charset.StandardCharsets.UTF_8)).patch(path), json);
    }

    /** DELETE. */
    public void delete(String path) {
        send("DELETE", path, request -> request.delete(path), null);
    }

    /** POST of one file as multipart form data. */
    public void postFile(String path, String partName, String fileName, String contentType, byte[] content) {
        send("POST", path, request -> request.multiPart(new MultiPartSpecBuilder(content)
                .controlName(partName).fileName(fileName).mimeType(contentType).build()).post(path),
                "(file " + fileName + ", " + contentType + ", " + content.length + " bytes)");
    }

    // ---- inside ----

    private void send(String method, String path, java.util.function.Function<RequestSpecification, Response> call, String sent) {
        RequestSpecification request = RestAssured.given()
                .baseUri("http://localhost")
                .port(Integer.parseInt(environment.getRequiredProperty("local.server.port")))
                .redirects().follow(false)
                // Send the headers exactly as given; do not add a charset to the content type.
                .config(RestAssuredConfig.config().encoderConfig(
                        EncoderConfig.encoderConfig().appendDefaultContentCharsetToContentTypeIfUndefined(false)));
        String token = context.token();
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        Response response = call.apply(request);
        Map<String, String> headers = new LinkedHashMap<>();
        response.getHeaders().forEach(header -> headers.putIfAbsent(header.getName().toLowerCase(java.util.Locale.ROOT), header.getValue()));
        context.record(new Answer(method + " " + path + (sent == null ? "" : " " + sent), response.statusCode(), headers, response.asString()));
    }

    private static String toJson(Object body) {
        if (body instanceof String) {
            return (String) body;
        }
        try {
            return JSON.writeValueAsString(body);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Cannot write the request body as JSON: " + body, e);
        }
    }
}
