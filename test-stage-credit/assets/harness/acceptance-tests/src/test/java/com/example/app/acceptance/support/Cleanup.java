// test-credit harness v2
package com.example.app.acceptance.support;

import io.cucumber.java.After;
import io.cucumber.java.Scenario;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Removes what a scenario created, newest first, after the scenario ends, whether it passed or failed.
 * A step that creates something registers how to remove it straight away, before checking anything, so a
 * failing check never leaves data behind. A new one is made for each scenario.
 */
public class Cleanup {

    private record Undo(String what, Runnable action) {
    }

    private final Deque<Undo> undos = new ArrayDeque<>();

    public void afterwards(String what, Runnable action) {
        undos.push(new Undo(what, action));
    }

    @After
    public void removeWhatThisScenarioCreated(Scenario scenario) {
        List<String> left = new ArrayList<>();
        while (!undos.isEmpty()) {
            Undo undo = undos.pop();
            try {
                undo.action().run();
            } catch (RuntimeException | AssertionError e) {
                left.add(undo.what() + " (" + e.getMessage() + ")");
            }
        }
        if (left.isEmpty()) {
            return;
        }
        String message = "Could not remove what this scenario created: " + String.join("; ", left);
        if (scenario.isFailed()) {
            scenario.log(message);   // the scenario's own failure is the one to read first
        } else {
            throw new AssertionError(message);
        }
    }
}
