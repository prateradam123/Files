// test-credit harness v2
package com.example.app.acceptance.support;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.util.Arrays;
import java.util.Locale;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The environment the tests run against, chosen with TEST_ENV (or -Dtest.env): qa, staging, local...
 * Its addresses and standing test data come from environments/NAME.properties; tokens come only from the
 * pipeline, as environment variables (API_TOKEN for the app, NAME_TOKEN for service NAME).
 *
 * <p>The tests create data, so an environment must opt in: its file must say env.allows-test-data=true.
 * Without that line, with a name that starts with "prod", or with an app.url host listed in its
 * refuse-hosts setting, the run refuses to start. Step classes ask for this in their constructor and
 * Cucumber gives each one the same instance for the scenario; the settings themselves are read once per run.
 */
public final class TestEnvironment {

    private static final Pattern SAFE_NAME = Pattern.compile("[A-Za-z0-9_.-]+");
    private static final Pattern LOOKS_LIKE_A_SECRET = Pattern.compile("(?i).*(token|secret|password).*");

    private static Properties settings;   // guarded by the class lock

    /** The deployed app under test. */
    public String appUrl() {
        return setting("app.url");
    }

    /** False only when the file says app.auth=none, for an app whose API takes no token. */
    public boolean appNeedsToken() {
        return !"none".equalsIgnoreCase(optional("app.auth", "bearer"));
    }

    /** The app's token, from API_TOKEN. */
    public String appToken() {
        return secret("API_TOKEN");
    }

    /** Another service, for Given steps that create data it owns: its address, and its token from NAME_TOKEN. */
    public String serviceUrl(String name) {
        return setting("service." + name + ".url");
    }

    public String serviceToken(String name) {
        return secret(tokenVariable(name));
    }

    /** The environment variable that holds a service's token: policy gives POLICY_TOKEN. */
    public static String tokenVariable(String serviceName) {
        return serviceName.toUpperCase(Locale.ROOT).replace('-', '_') + "_TOKEN";
    }

    /** Every service this environment file lists, for example [policy]. */
    public Set<String> serviceNames() {
        Set<String> names = new TreeSet<>();
        for (String key : all().stringPropertyNames()) {
            if (key.startsWith("service.") && key.endsWith(".url")) {
                names.add(key.substring("service.".length(), key.length() - ".url".length()));
            }
        }
        return names;
    }

    /** A standing test record this environment holds, such as data.customer. */
    public String data(String name) {
        return setting("data." + name);
    }

    /** The health endpoint's path. */
    public String healthPath() {
        return optional("health.path", "/actuator/health");
    }

    /** How long to wait to connect, in milliseconds (timeout.connect-ms, default 5000). */
    public int connectTimeoutMs() {
        return number("timeout.connect-ms", 5_000);
    }

    /** How long to wait for an answer once connected, in milliseconds (timeout.read-ms, default 30000). */
    public int readTimeoutMs() {
        return number("timeout.read-ms", 30_000);
    }

    /** The longest a run may take, in minutes (run.max-minutes, default 30): a token must outlive it. */
    public int runMaxMinutes() {
        return number("run.max-minutes", 30);
    }

    public String name() {
        return all().getProperty("env.name");
    }

    @Override
    public String toString() {
        return "TestEnvironment " + name() + " (" + optional("app.url", "no app.url") + ")";   // never prints a token
    }

    private String setting(String key) {
        String value = all().getProperty(key);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(key + " is not set in environments/" + name() + ".properties");
        }
        return value.trim();
    }

    private String optional(String key, String fallback) {
        String value = all().getProperty(key);
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    private int number(String key, int fallback) {
        String value = optional(key, String.valueOf(fallback));
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            throw new IllegalStateException(key + " in environments/" + name() + ".properties must be a whole number, not \"" + value + "\"");
        }
    }

    private static String secret(String variable) {
        String value = System.getenv(variable);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(variable + " is not set; the pipeline passes it from a credential");
        }
        return value.trim();
    }

    private static synchronized Properties all() {
        if (settings == null) {
            settings = load();
        }
        return settings;
    }

    private static Properties load() {
        String name = System.getProperty("test.env", System.getenv("TEST_ENV"));
        if (name == null || name.isBlank()) {
            throw new IllegalStateException("No environment named. Set TEST_ENV to the environment to test, such as qa;"
                    + " it picks environments/NAME.properties.");
        }
        name = name.trim();
        if (!SAFE_NAME.matcher(name).matches()) {
            throw new IllegalStateException("TEST_ENV \"" + name + "\" is not a plain environment name (letters, digits, - _ .)");
        }
        if (name.toLowerCase(Locale.ROOT).startsWith("prod")) {
            throw new IllegalStateException("Refusing to run: TEST_ENV=" + name + " looks like production. These tests create data and never run against production.");
        }
        Properties loaded = new Properties();
        try (InputStream file = TestEnvironment.class.getResourceAsStream("/environments/" + name + ".properties")) {
            if (file == null) {
                throw new IllegalStateException("Unknown environment \"" + name + "\": there is no environments/" + name + ".properties");
            }
            loaded.load(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        if (!"true".equalsIgnoreCase(loaded.getProperty("env.allows-test-data", "").trim())) {
            throw new IllegalStateException("Refusing to run: environments/" + name + ".properties does not say env.allows-test-data=true."
                    + " Add that line only if this environment may hold the data these tests create and remove.");
        }
        for (String key : loaded.stringPropertyNames()) {
            if (LOOKS_LIKE_A_SECRET.matcher(key).matches()) {
                throw new IllegalStateException("environments/" + name + ".properties has a setting called " + key
                        + ". Tokens never go in this file: the pipeline passes them as environment variables.");
            }
        }
        Set<String> refused = Arrays.stream(loaded.getProperty("refuse-hosts", "").split(","))
                .map(h -> h.trim().toLowerCase(Locale.ROOT)).filter(h -> !h.isEmpty()).collect(Collectors.toSet());
        for (String key : loaded.stringPropertyNames()) {
            if (key.equals("app.url") || (key.startsWith("service.") && key.endsWith(".url"))) {
                String host = hostOf(loaded.getProperty(key), key, name);
                if (refused.contains(host)) {
                    throw new IllegalStateException("Refusing to run: " + key + " in environments/" + name + ".properties points at "
                            + host + ", which is listed in refuse-hosts.");
                }
            }
        }
        loaded.setProperty("env.name", name);
        return loaded;
    }

    private static String hostOf(String url, String key, String envName) {
        try {
            String host = URI.create(url.trim()).getHost();
            if (host != null) {
                return host.toLowerCase(Locale.ROOT);
            }
        } catch (IllegalArgumentException e) {
            // falls through to the message below
        }
        throw new IllegalStateException(key + " in environments/" + envName + ".properties is not a URL with a host: " + url);
    }
}
