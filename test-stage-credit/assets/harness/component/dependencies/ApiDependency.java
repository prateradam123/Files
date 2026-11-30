// test-credit harness v2
package com.example.app.component.dependencies;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.request;
import static com.github.tomakehurst.wiremock.client.WireMock.requestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ScenarioMappingBuilder;
import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import com.github.tomakehurst.wiremock.stubbing.ServeEvent;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.test.context.DynamicPropertyRegistry;

/** One HTTP service this app calls, replaced by a WireMock server. */
public final class ApiDependency implements Dependency {

    private final String name;
    private final String addressProperty;

    // Plain-text HTTP/2 is off: Spring's RestClient on the JDK HTTP client fails against WireMock with it on.
    private final WireMockServer server = new WireMockServer(options().dynamicPort().http2PlainDisabled(true));

    public ApiDependency(String name, String addressProperty) {
        this.name = name;
        this.addressProperty = addressProperty;
        server.start();
    }

    /** The WireMock server itself. Use it the normal way: server().stubFor(...), server().verify(...). */
    public WireMockServer server() {
        return server;
    }

    // ---- helpers ----

    /** Every call fails the way a service that is really down does: the connection is dropped before any answer. */
    public void isDown() {
        server.stubFor(any(anyUrl()).willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));
    }

    /** Every call is answered 503, as by a service or gateway that is up but cannot serve. */
    public void isUnavailable() {
        server.stubFor(any(anyUrl()).willReturn(aResponse().withStatus(503)));
    }

    /** Every call answers only after a delay. Use one longer than the app's timeout. */
    public void isSlow(int milliseconds) {
        server.stubFor(any(anyUrl()).willReturn(aResponse().withStatus(200).withFixedDelay(milliseconds)));
    }

    /** Answers with each status in turn, then keeps giving the last one: answersInOrder("POST", "/charges", 503, 503, 201). */
    public void answersInOrder(String method, String path, int... statuses) {
        String scenario = method + " " + path;
        for (int i = 0; i < statuses.length; i++) {
            ScenarioMappingBuilder stub = request(method, urlPathEqualTo(path)).inScenario(scenario)
                    .whenScenarioStateIs(i == 0 ? Scenario.STARTED : "answer " + i)
                    .willReturn(aResponse().withStatus(statuses[i]));
            server.stubFor(i < statuses.length - 1 ? stub.willSetStateTo("answer " + (i + 1)) : stub);
        }
    }

    /** The calls of this kind the app made. Fails if there were none. */
    public Received received(String method, String path) {
        List<LoggedRequest> calls = server.findAll(requestedFor(method, urlPathEqualTo(path)));
        if (calls.isEmpty()) {
            throw new AssertionError(name + " never received " + method + " " + path + ". It received: " + everyCall());
        }
        return new Received(calls);
    }

    /** Fails unless the app made no call to this service at all. */
    public void receivedNothing() {
        if (!everyCall().isEmpty()) {
            throw new AssertionError(name + " should not have been called, but received: " + everyCall());
        }
    }

    public static final class Received {

        private final List<LoggedRequest> calls;

        private Received(List<LoggedRequest> calls) {
            this.calls = calls;
        }

        public int times() {
            return calls.size();
        }

        /** What the app sent on the most recent call, as JSON. */
        public JsonNode json() {
            return json(calls.size() - 1);
        }

        /** What the app sent on each call, oldest first, as JSON: for an app that calls several times. */
        public List<JsonNode> allJson() {
            List<JsonNode> bodies = new ArrayList<>();
            for (int i = 0; i < calls.size(); i++) {
                bodies.add(json(i));
            }
            return bodies;
        }

        private JsonNode json(int index) {
            String body = calls.get(index).getBodyAsString();
            try {
                return new ObjectMapper().readTree(body);
            } catch (Exception e) {
                throw new AssertionError("The app did not send JSON: " + body, e);
            }
        }
    }

    // ---- for the harness ----

    public String name() {
        return name;
    }

    @Override
    public void pointTheAppAtIt(DynamicPropertyRegistry registry) {
        registry.add(addressProperty, server::baseUrl);
    }

    @Override
    public void reset() {
        server.resetAll();
    }

    /** A call the scenario never said how to answer is a forgotten Given, and can pass for the wrong reason. */
    @Override
    public void check() {
        List<String> unanswered = server.findAllUnmatchedRequests().stream().map(ApiDependency::describe).collect(Collectors.toList());
        if (!unanswered.isEmpty()) {
            throw new AssertionError(name + " was called, but the scenario never said how it should answer: "
                    + unanswered + ". Add a Given step that sets this up.");
        }
    }

    /** Every call this service received, oldest first: method, URL, body, and whether a stub answered it. */
    @Override
    public String describe() {
        List<ServeEvent> events = new ArrayList<>(server.getAllServeEvents());
        java.util.Collections.reverse(events);   // WireMock lists the newest first
        StringBuilder text = new StringBuilder(name + " (API) received " + events.size() + " call(s):");
        for (ServeEvent event : events) {
            LoggedRequest call = event.getRequest();
            text.append("\n  ").append(call.getMethod()).append(' ').append(call.getUrl())
                    .append(!event.getWasMatched() ? "  -> NO STUB MATCHED"
                            : event.getResponseDefinition().getFault() != null ? "  -> " + event.getResponseDefinition().getFault()
                            : "  -> " + event.getResponse().getStatus());
            String body = call.getBodyAsString();
            if (body != null && !body.isEmpty()) {
                text.append("\n    body: ").append(body);
            }
        }
        return text.toString();
    }

    private List<String> everyCall() {
        return server.findAll(requestedFor("ANY", anyUrl())).stream().map(ApiDependency::describe).collect(Collectors.toList());
    }

    private static String describe(LoggedRequest call) {
        return call.getMethod() + " " + call.getUrl();
    }
}
