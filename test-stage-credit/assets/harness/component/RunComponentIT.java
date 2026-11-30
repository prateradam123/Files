// test-credit harness v2
package com.example.app.component;

import static io.cucumber.junit.platform.engine.Constants.GLUE_PROPERTY_NAME;
import static io.cucumber.junit.platform.engine.Constants.PLUGIN_PROPERTY_NAME;

import org.junit.platform.suite.api.ConfigurationParameter;
import org.junit.platform.suite.api.IncludeEngines;
import org.junit.platform.suite.api.SelectClasspathResource;
import org.junit.platform.suite.api.Suite;

/**
 * Runs every feature file under src/test/resources/features/component.
 *
 * <p>Two things make the build put these results in the component folder and nowhere else. Do not
 * change either without changing the build setup to match:
 * the class name ends in IT, so the unit test run does not pick it up; and every feature file starts
 * with the tag @component, which is what the component test run selects on.
 *
 * <p>ADAPT: the glue package, to this app's component package.
 */
@Suite
@IncludeEngines("cucumber")
@SelectClasspathResource("features/component")
@ConfigurationParameter(key = GLUE_PROPERTY_NAME, value = "com.example.app.component")
@ConfigurationParameter(key = PLUGIN_PROPERTY_NAME, value = "pretty")
class RunComponentIT {
}
