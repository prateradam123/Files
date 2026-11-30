// test-credit harness v2
package com.example.app.acceptance;

import static io.cucumber.junit.platform.engine.Constants.GLUE_PROPERTY_NAME;
import static io.cucumber.junit.platform.engine.Constants.PLUGIN_PROPERTY_NAME;

import org.junit.platform.suite.api.ConfigurationParameter;
import org.junit.platform.suite.api.IncludeEngines;
import org.junit.platform.suite.api.SelectClasspathResource;
import org.junit.platform.suite.api.Suite;

/**
 * The e2e tests: every feature file under features/e2e, and nothing else.
 * Its pipeline stage runs: TEST_ENV=qa API_TOKEN=... mvn -B -f acceptance-tests/pom.xml clean test -Dtest=RunE2eTest
 * Report for the upload: target/cucumber-reports/e2e.xml
 *
 * <p>The glue package covers support (RunGate, which checks the environment, the tokens and the app's health once
 * before the first scenario) and steps. Scenarios run one at a time. To run them in parallel see
 * junit-platform.properties: every name a scenario creates must use Unique first.
 *
 * <p>ADAPT: the glue package, if the step classes live somewhere else.
 */
@Suite
@IncludeEngines("cucumber")
@SelectClasspathResource("features/e2e")
@ConfigurationParameter(key = GLUE_PROPERTY_NAME, value = "com.example.app.acceptance")   // ADAPT
@ConfigurationParameter(key = PLUGIN_PROPERTY_NAME, value = "pretty, junit:target/cucumber-reports/e2e.xml")
class RunE2eTest {
}
