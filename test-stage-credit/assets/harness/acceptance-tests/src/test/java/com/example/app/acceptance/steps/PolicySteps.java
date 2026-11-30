// test-credit harness v2
package com.example.app.acceptance.steps;

import com.example.app.acceptance.support.Cleanup;
import com.example.app.acceptance.support.ScenarioContext;
import com.example.app.acceptance.support.ServiceClient;
import com.example.app.acceptance.support.TestEnvironment;
import io.cucumber.java.en.Given;
import io.restassured.response.Response;
import java.util.Map;

/**
 * An example of a Given step that creates data through another service, here called "policy". It is not used
 * by any shipped feature; copy its shape, then delete or rename it.
 *
 * <p>The service's address is service.policy.url in the environment file and its token is POLICY_TOKEN, which
 * the pipeline stage must pass. Register the cleanup straight after creating, before checking the answer, so
 * a failing check never leaves the record behind.
 *
 * <p>ADAPT: the service name, the paths and the body. Delete this file if no scenario needs another service.
 */
public class PolicySteps {

    private final TestEnvironment env;
    private final ScenarioContext context;
    private final Cleanup cleanup;

    public PolicySteps(TestEnvironment env, ScenarioContext context, Cleanup cleanup) {
        this.env = env;
        this.context = context;
        this.cleanup = cleanup;
    }

    @Given("the customer has a policy")   // ADAPT
    public void theCustomerHasAPolicy() {
        ServiceClient policy = new ServiceClient(env, "policy");   // ADAPT
        Response created = policy.post("/policies", Map.of("customerRef", env.data("customer")));   // ADAPT
        if (created.statusCode() == 201) {
            String id = created.path("id");
            context.remember("the policy", id);
            cleanup.afterwards("policy " + id, () -> policy.delete("/policies/{id}", id).then().statusCode(204));   // ADAPT
        }
        created.then().statusCode(201);
    }
}
