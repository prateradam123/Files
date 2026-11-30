// test-credit harness v2
package com.example.app.contract;

import au.com.dius.pact.provider.junit5.HttpTestTarget;
import au.com.dius.pact.provider.junit5.PactVerificationContext;
import au.com.dius.pact.provider.junit5.PactVerificationInvocationContextProvider;
import au.com.dius.pact.provider.junitsupport.Provider;
import au.com.dius.pact.provider.junitsupport.State;
import au.com.dius.pact.provider.junitsupport.loader.PactBroker;
import au.com.dius.pact.provider.junitsupport.loader.PactBrokerConsumerVersionSelectors;
import au.com.dius.pact.provider.junitsupport.loader.SelectorBuilder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.TestTemplate;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
// Spring Boot 2.7 and 3.x: this import. Boot 2.0 to 2.6 use org.springframework.boot.web.server.LocalServerPort;
// Boot 4 uses org.springframework.boot.web.server.test.LocalServerPort.
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * Replays the pacts that consumers have published for this app against the running app.
 *
 * <p>It runs only where the pipeline passes -Dpactbroker.url=... (and -Dpactbroker.auth.token=...).
 * Without it, as on a developer's machine or a build with no broker, the test is skipped and the build
 * stays green. Also pass -Dpact.provider.branch=&lt;branch&gt; always, and in the pipeline
 * -Dpact.verifier.publishResults=true -Dpact.provider.version=&lt;commit&gt; to publish the results.
 *
 * <p>Which pacts are verified: the consumers' main-branch pacts, those deployed or released, and those from a
 * consumer branch with the same name as this app's branch. A pact that is still pending (this provider
 * version has never verified it) can fail without failing the build, so a consumer's experiment cannot
 * break this team's main pipeline.
 *
 * <p>ADAPT: the provider name (this app's name in PactFlow) and one @State method for every
 * provider state named in the pacts.
 */
@Tag("contract")
@EnabledIfSystemProperty(named = "pactbroker.url", matches = ".+")
@Provider("example-app")
@PactBroker(
        enablePendingPacts = "true",
        providerBranch = "${pact.provider.branch}",
        includeWipPactsSince = "${pactbroker.includeWipPactsSince:2024-01-01}")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ProviderPactTest {

    @PactBrokerConsumerVersionSelectors
    public static SelectorBuilder consumerVersionSelectors() {
        return new SelectorBuilder().mainBranch().deployedOrReleased().matchingBranch();
    }

    @LocalServerPort
    int port;

    @BeforeEach
    void pointPactAtTheRunningApp(PactVerificationContext context) {
        context.setTarget(new HttpTestTarget("localhost", port));
    }

    @TestTemplate
    @ExtendWith(PactVerificationInvocationContextProvider.class)
    void verifyEachInteraction(PactVerificationContext context) {
        context.verifyInteraction();
    }

    @State("an example state named in a consumer's pact")
    void exampleState() {
        // Put the app into the state the consumer's scenario assumes, for example by saving a row.
    }
}
