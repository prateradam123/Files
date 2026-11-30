// test-credit harness v2
package com.example.app.acceptance.support;

import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Names for things a scenario creates, unique across scenarios, parallel scenarios and pipeline runs that
 * overlap, so no scenario ever finds another one's data. Each name carries this run's id, so whatever a
 * run left behind can be traced to it.
 */
public final class Unique {

    /** This run: when it started and a random part, such as "at-m3x9k2-4f1a". */
    public static final String RUN = "at-" + Long.toString(System.currentTimeMillis() / 1000, 36)
            + "-" + Integer.toHexString(ThreadLocalRandom.current().nextInt(0x1000, 0x10000));

    private static final AtomicInteger NEXT = new AtomicInteger();

    private Unique() {
    }

    /** For example name("WIDGET") gives "WIDGET-at-m3x9k2-4f1a-7". */
    public static String name(String base) {
        return base + "-" + RUN + "-" + NEXT.incrementAndGet();
    }
}
