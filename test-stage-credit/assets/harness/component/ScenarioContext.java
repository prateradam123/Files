// test-credit harness v2
package com.example.app.component;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.MissingNode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * What one scenario knows: the answers the app gave it, the caller's token, and the ids it has given names
 * ("claim A" is this id). Cucumber makes a new one for each scenario, so nothing leaks from one scenario to
 * the next, and every step class of the scenario shares the same one. Steps ask for it with @Autowired.
 *
 * <p>It is registered in ComponentTestConfiguration with @Bean @ScenarioScope, never with @Component: a scanned
 * class would also be found by the team's other @SpringBootTest tests, which have no scenario.
 *
 * <p>Methods only, no public fields, and no final methods. Spring hands steps a proxy of this class, and a
 * public field read through the proxy is the proxy's own empty copy, not the scenario's (it was seen to leak
 * state between scenarios). The class must stay non-final with a constructor that takes no arguments.
 *
 * <p>The scope belongs to the thread that runs the steps. Code that runs on another thread, such as
 * Awaitility's default polling thread, cannot see it; ComponentTestConfiguration therefore tells Awaitility to
 * poll in the calling thread. Anything else a step starts on its own thread must be handed what it needs.
 */
public class ScenarioContext {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final List<Answer> answers = new ArrayList<>();
    private final Map<String, String> ids = new LinkedHashMap<>();
    private String token;

    // ---- who is calling ----

    /** Calls to the app from now on carry this bearer token. */
    public void signedInWith(String token) {
        this.token = token;
    }

    /** Calls to the app from now on carry no token. */
    public void signedOut() {
        this.token = null;
    }

    /** The caller's token, or null for none. */
    public String token() {
        return token;
    }

    // ---- what the app answered ----

    /** Written by AppClient after every call. */
    public void record(Answer answer) {
        answers.add(answer);
    }

    /** The app's last answer. Fails if the scenario has not called the app yet. */
    public Answer answer() {
        if (answers.isEmpty()) {
            throw new AssertionError("The scenario has not called the app yet, so there is no answer to look at");
        }
        return answers.get(answers.size() - 1);
    }

    /** Every answer in this scenario, oldest first. */
    public List<Answer> answers() {
        return List.copyOf(answers);
    }

    /** The status of the last answer. */
    public int status() {
        return answer().status();
    }

    /** The last answer's body as JSON: read with json().path("id").asText(). An empty body gives a missing node. */
    public JsonNode json() {
        return answer().json();
    }

    /** The last answer's header, or null. */
    public String header(String name) {
        return answer().header(name);
    }

    // ---- named ids ----

    /** Gives an id a name for later steps: remember("claim A", id). */
    public void remember(String name, Object id) {
        ids.put(name, String.valueOf(id));
    }

    /** The id behind a name. Fails, naming the names there are, if no step remembered it. */
    public String id(String name) {
        String id = ids.get(name);
        if (id == null) {
            throw new IllegalArgumentException("Nothing called \"" + name + "\" was set up by a step. It has: " + ids.keySet());
        }
        return id;
    }

    /** The id behind a name, as a UUID. */
    public UUID uuid(String name) {
        return UUID.fromString(id(name));
    }

    /** The id behind a name, as a number. */
    public long number(String name) {
        return Long.parseLong(id(name));
    }

    /** For the failure report. */
    public String describe() {
        StringBuilder text = new StringBuilder("names: " + ids);
        text.append("\ncalls to the app: ").append(answers.size());
        for (Answer answer : answers) {
            text.append("\n  ").append(answer);
        }
        return text.toString();
    }

    /** One answer from the app, with the request that led to it. A plain value: no HTTP library types. */
    public static final class Answer {

        private final String request;
        private final int status;
        private final Map<String, String> headers;
        private final String body;

        public Answer(String request, int status, Map<String, String> headers, String body) {
            this.request = request;
            this.status = status;
            this.headers = headers;
            this.body = body == null ? "" : body;
        }

        public int status() {
            return status;
        }

        /** The body as text. */
        public String text() {
            return body;
        }

        /** The body as JSON. An empty body gives a missing node, whose path(...) is safe to call. */
        public JsonNode json() {
            if (body.isBlank()) {
                return MissingNode.getInstance();
            }
            try {
                return JSON.readTree(body);
            } catch (Exception e) {
                throw new AssertionError("The app's answer to " + request + " is not JSON: " + body, e);
            }
        }

        /** The first value of a header, whatever its capitalisation, or null. */
        public String header(String name) {
            return headers.get(name.toLowerCase(Locale.ROOT));
        }

        @Override
        public String toString() {
            return request + " -> " + status + (body.isEmpty() ? "" : " " + body);
        }
    }
}
