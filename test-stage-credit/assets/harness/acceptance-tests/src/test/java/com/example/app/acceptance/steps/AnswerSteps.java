// test-credit harness v2
package com.example.app.acceptance.steps;

import com.example.app.acceptance.support.ScenarioContext;
import io.cucumber.java.en.Then;

/** Checks on the last answer that do not belong to one part of the app. */
public class AnswerSteps {

    private final ScenarioContext context;

    public AnswerSteps(ScenarioContext context) {
        this.context = context;
    }

    @Then("nothing is found")
    public void nothingFound() {
        context.last().then().statusCode(404);
    }

    @Then("they are turned away")
    public void turnedAway() {
        context.last().then().statusCode(401);
    }
}
