// test-credit harness v2
package com.example.app.component.dependencies;

import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.function.Supplier;
import org.awaitility.core.ConditionTimeoutException;

/**
 * How long every stand-in, and every step that polls, waits for something the app does by itself. One
 * number, so a slow build machine is fixed in one place. Waiting is done with Awaitility, never with sleeps.
 *
 * <p>What it stands in for: nothing outside the app. It is the shared wait of the messaging stand-ins
 * (KafkaDependency, SqsDependency, JmsDependency), which use it to wait for the app to go idle, and a step may
 * use it for the same reason: {@code Waiting.until("the claim to be paid", () -> ...)} and
 * {@code await().atMost(Waiting.TIMEOUT)} then share one timeout. The core harness has no equivalent, and
 * ClockDependency, LoginDependency and the other dependencies do not need it: copy it only together with a
 * messaging stand-in.
 *
 * <p>Awaitility polls on its own thread unless told otherwise, and Cucumber's scenario scope is bound to
 * the scenario's thread, so a poll that touches a scenario-scoped bean fails there. ComponentTestConfiguration
 * calls {@code Awaitility.pollInSameThread()} once for the whole run, which keeps every poll on the scenario's thread.
 *
 * <p>Needs awaitility at test scope (Spring Boot manages it). Run with Awaitility 4.2.2 on Java 21. Nothing
 * here is believed to differ for older apps (Boot 2.7 manages Awaitility 4.2): not run.
 */
public final class Waiting {

    /** The longest anything waits for the app. ADAPT: raise it for a slow machine. */
    public static final Duration TIMEOUT = Duration.ofSeconds(20);

    private static final Duration POLL = Duration.ofMillis(100);

    private Waiting() {
    }

    /**
     * Waits until {@code stillWaitingFor} returns null. While it returns text, that text says what is not
     * done yet, and if time runs out it is the failure message.
     */
    public static void until(String what, Supplier<String> stillWaitingFor) {
        String[] last = {"nothing checked yet"};
        try {
            await(what).atMost(TIMEOUT).pollDelay(Duration.ZERO).pollInterval(POLL).until(() -> {
                String pending = stillWaitingFor.get();
                if (pending != null) {
                    last[0] = pending;
                }
                return pending == null;
            });
        } catch (ConditionTimeoutException e) {
            throw new AssertionError("Gave up after " + TIMEOUT.toSeconds() + " seconds waiting for " + what + ". Still: " + last[0], e);
        }
    }

    /** Waits until the value has stayed the same for {@code period}. */
    public static void untilUnchangedFor(String what, Duration period, Supplier<Object> value) {
        Object[] seen = {null};
        long[] since = {System.nanoTime()};
        try {
            await(what).atMost(TIMEOUT).pollDelay(Duration.ZERO).pollInterval(POLL).until(() -> {
                Object now = value.get();
                if (!now.equals(seen[0])) {
                    seen[0] = now;
                    since[0] = System.nanoTime();
                }
                return System.nanoTime() - since[0] >= period.toNanos();
            });
        } catch (ConditionTimeoutException e) {
            throw new AssertionError("Gave up after " + TIMEOUT.toSeconds() + " seconds waiting for " + what + " to settle", e);
        }
    }

    /** Watches for {@code period}. The moment {@code problem} returns text, fails with it. */
    public static void staysQuiet(Duration period, Supplier<String> problem) {
        long end = System.nanoTime() + period.toNanos();
        await("a quiet " + period.toMillis() + " ms").atMost(period.plus(TIMEOUT)).pollDelay(Duration.ZERO).pollInterval(POLL).until(() -> {
            String found = problem.get();
            if (found != null) {
                throw new AssertionError(found);
            }
            return System.nanoTime() >= end;
        });
    }
}
