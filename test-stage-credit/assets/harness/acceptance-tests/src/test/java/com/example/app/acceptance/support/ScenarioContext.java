// test-credit harness v2
package com.example.app.acceptance.support;

import io.restassured.response.Response;
import java.util.HashMap;
import java.util.Map;

/**
 * What one scenario knows: the ids of what it has created, by the name its steps use for it
 * ("the order", "order A"), and the last answer from the app. Shared by every step class in that
 * scenario. A new one is made for each scenario, so nothing carries over.
 */
public class ScenarioContext {

    private final Map<String, String> ids = new HashMap<>();
    private Response last;

    public void remember(String name, String id) {
        ids.put(name, id);
    }

    public String id(String name) {
        String id = ids.get(name);
        if (id == null) {
            throw new IllegalStateException("Nothing called \"" + name + "\" has been created in this scenario; known: " + ids.keySet());
        }
        return id;
    }

    /** Set by AppClient after each call; Then steps check it. */
    public void answered(Response response) {
        this.last = response;
    }

    /** The answer to the most recent call this scenario made to the app. */
    public Response last() {
        if (last == null) {
            throw new IllegalStateException("No call to the app has been made yet in this scenario");
        }
        return last;
    }
}
