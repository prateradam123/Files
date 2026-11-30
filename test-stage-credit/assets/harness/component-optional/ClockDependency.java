// test-credit harness v2
package com.example.app.component.dependencies;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;

/**
 * The time the app sees, replaced by a clock that stands still until a scenario moves it: moveOn(Duration)
 * or setTo(Instant). It takes the place of every java.time.Clock bean the app defines, and goes back to its
 * start instant before each scenario.
 *
 * <p>Optional. Copy it into the dependencies package only for an app whose scenarios depend on the passing of
 * time (drafts that expire, tokens or holds that run out, a rule about "30 days"), add a field and a clock()
 * method to Dependencies, and put it in all().
 *
 * <p>What the app must do for this to work:
 * <ul>
 * <li>Take the time from a Clock bean, such as {@code @Bean Clock clock() { return Clock.systemUTC(); }}, and
 * call {@code Instant.now(clock)} or {@code LocalDate.now(clock)}, not {@code Instant.now()}. Moving a call
 * from the system time to an injected Clock is a small legitimate production change, like making the
 * S3Client a bean; the PR says so. If the app has no Clock bean, the harness fails at start-up with a message
 * saying so.</li>
 * <li>Have its jobs run by calling the job bean's method from the step, with the job's cron property set to
 * "-" in ComponentTestConfiguration so the scheduler never fires it by itself. Moving this clock does not make
 * a scheduler fire: a scheduled method is called by the step, after moveOn.</li>
 * </ul>
 *
 * <p>What does not follow this clock: JPA auditing (@CreatedDate and the like, unless the app gives it a
 * DateTimeProvider that reads the Clock bean), the database's own now() and defaults, rows a step saves with
 * the system time, JWT validation in Spring Security (it reads the system time, so tokens from LoginDependency
 * are valid whatever this clock says), WireMock, and code that calls the system time directly.
 *
 * <p>The start instant is fixed for the whole run. The no-argument constructor uses the moment the run
 * started; a step that writes dates into a request should take them from clock().instant() or from
 * today(), not from the system time, so the two agree.
 */
public final class ClockDependency implements Dependency {

    private final Instant start;
    private final MutableClock clock;

    /** Starts at the moment the run starts, rounded down to the second, in UTC. */
    public ClockDependency() {
        this(Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS));
    }

    /** @param start the instant the clock shows at the beginning of every scenario */
    public ClockDependency(Instant start) {
        this.start = start;
        this.clock = new MutableClock(start);
    }

    /** The clock the app is given. Steps may also pass it on, or ask it for the time. */
    public Clock clock() {
        return clock;
    }

    // ---- helpers ----

    /** Moves the time forward (or back, with a negative duration). */
    public void moveOn(Duration duration) {
        clock.now.updateAndGet(now -> now.plus(duration));
    }

    /** Sets the time. */
    public void setTo(Instant instant) {
        clock.now.set(instant);
    }

    /** The date the app sees now, in UTC. */
    public java.time.LocalDate today() {
        return java.time.LocalDate.now(clock);
    }

    /** The time the app sees now. */
    public Instant now() {
        return clock.instant();
    }

    // ---- for the harness ----

    @Override
    public void replaceTheAppsBeans(ConfigurableListableBeanFactory beans) {
        Dependency.replaceBeansOfType(beans, Clock.class, clock);
    }

    @Override
    public void reset() {
        clock.now.set(start);
    }

    @Override
    public String describe() {
        return "clock: shows " + clock.instant() + " (started at " + start + ")";
    }

    private static final class MutableClock extends Clock {

        private final AtomicReference<Instant> now;
        private final ZoneId zone;

        MutableClock(Instant start) {
            this(new AtomicReference<>(start), ZoneOffset.UTC);
        }

        private MutableClock(AtomicReference<Instant> now, ZoneId zone) {
            this.now = now;
            this.zone = zone;
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        /** Shares the same moving time, in another zone: what the JDK expects of withZone. */
        @Override
        public Clock withZone(ZoneId zone) {
            return new MutableClock(now, zone);
        }

        @Override
        public Instant instant() {
            return now.get();
        }
    }
}
