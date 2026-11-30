// test-credit harness v2
package com.example.app.component.dependencies;

import jakarta.jms.Connection;
import jakarta.jms.JMSException;
import jakarta.jms.MessageConsumer;
import jakarta.jms.MessageProducer;
import jakarta.jms.QueueBrowser;
import jakarta.jms.Session;
import jakarta.jms.TextMessage;
import jakarta.jms.XAConnectionFactory;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.activemq.artemis.api.core.QueueConfiguration;
import org.apache.activemq.artemis.api.core.RoutingType;
import org.apache.activemq.artemis.api.core.SimpleString;
import org.apache.activemq.artemis.core.config.Configuration;
import org.apache.activemq.artemis.core.config.impl.ConfigurationImpl;
import org.apache.activemq.artemis.core.server.Queue;
import org.apache.activemq.artemis.core.server.embedded.EmbeddedActiveMQ;
import org.apache.activemq.artemis.core.settings.impl.AddressSettings;
import org.apache.activemq.artemis.jms.client.ActiveMQConnectionFactory;
import org.apache.activemq.artemis.jms.client.ActiveMQXAConnectionFactory;
import org.springframework.beans.factory.support.AbstractBeanDefinition;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.jms.connection.CachingConnectionFactory;
import org.springframework.test.context.DynamicPropertyRegistry;

/**
 * The JMS broker this app talks to, replaced by an Apache ActiveMQ Artemis broker started inside the
 * test's own JVM. It listens on no port: the app reaches it "in-VM".
 *
 * <p>Optional. Copy it, with Waiting.java, into the dependencies package only for an app that uses JMS, add a
 * field and a jms() method to Dependencies, and put it in all().
 *
 * <p>Stands in for: the app's real JMS broker, whatever it is, as long as the app uses plain JMS on it.
 * Replaces: every bean of type {@code jakarta.jms.ConnectionFactory} the app defines, with an in-VM
 * Artemis one. Every container factory and JmsTemplate the app builds on that bean is kept and works
 * unchanged. Three kinds of bean are told apart: a bean that is a Spring {@code CachingConnectionFactory}
 * (or declared with that type) gets a new CachingConnectionFactory around the in-VM one, so injection still
 * works; a bean that is also an {@code XAConnectionFactory} gets the in-VM XA factory; anything else gets
 * the plain in-VM factory. If the app wraps its factory in a pool (a JmsPoolConnectionFactory, say)
 * the wrapper is replaced by the plain factory, which is fine unless the app's code depends on the pool's type.
 *
 * <p>Boot's own JMS support: Spring Boot's Artemis auto-configuration backs off when the app defines a
 * ConnectionFactory, as most apps with their own broker do. An app that instead uses Boot's
 * {@code spring.artemis.*} settings would otherwise find artemis-server on the test classpath and have Boot
 * start a second embedded broker of its own on vm://0 beside this one; so pointTheAppAtIt switches that off
 * ({@code spring.artemis.embedded.enabled=false}) and this broker uses another in-VM id (vm://101).
 * Boot's JmsTemplate and listener container factory are untouched: they take whichever ConnectionFactory is there.
 *
 * <p>Broker behaviour is set, not left to Artemis defaults: by default a message the app keeps rolling
 * back is redelivered 3 times and then moved to a queue named DLQ; both are set in {@link Settings} and
 * can be changed, to what the app's real broker is set to. DLQ is one of the queues, so
 * {@code published("DLQ", 1)} sees the poison message.
 *
 * <p>Helpers, the same names as KafkaDependency and SqsDependency: send, published, nothingPublished.
 * reset() first waits until the app is idle (no message being delivered or waiting to be redelivered to
 * a listener), then empties every queue and checks each is empty. nothingPublished() waits for the same
 * idleness first. Do not call published() on a queue the app itself reads from: it would compete with the
 * app's listener. describe() reports, per queue, what the scenario has read so far and what is still waiting.
 *
 * <p>Needs, at test scope: {@code org.apache.activemq:artemis-jakarta-server} (Spring Boot manages it) and
 * awaitility. The app has its own JMS client for its real broker. Run on: Spring Boot 3.4.1, Spring Framework
 * 6.2.1, Artemis 2.37.0, Awaitility 4.2.2, Java 21. Also ran on Spring Boot 2.7.18 (javax.jms, Artemis 2.19)
 * with these changes: test dependency {@code artemis-server} in place of artemis-jakarta-server (the app's own
 * javax JMS client stays), every jakarta.jms import and name changed to javax.jms, and the three lines marked
 * OLDER. An app whose real broker is not Artemis (ActiveMQ Classic, IBM MQ, Qpid) is fine as
 * long as it sticks to plain JMS; broker-specific features (virtual topics, IBM MQ properties) do not work.
 *
 * <p>ADAPT: list every queue the app reads or writes in the constructor. For a topic, make a queue of the
 * same name and have the app use it in the test, or extend the queue creation with a multicast address.
 */
public final class JmsDependency implements Dependency {

    private static final String IN_VM = "vm://101";

    /** What the broker does with a message the app cannot handle. Defaults: 3 attempts, then the queue named DLQ. */
    public static final class Settings {

        private int maxDeliveryAttempts = 3;
        private String deadLetterQueue = "DLQ";
        private long redeliveryDelayMillis = 0;

        public static Settings broker() {
            return new Settings();
        }

        public Settings maxDeliveryAttempts(int attempts) {
            this.maxDeliveryAttempts = attempts;
            return this;
        }

        public Settings deadLetterQueue(String name) {
            this.deadLetterQueue = name;
            return this;
        }

        public Settings redeliveryDelay(Duration delay) {
            this.redeliveryDelayMillis = delay.toMillis();
            return this;
        }
    }

    private final EmbeddedActiveMQ broker = new EmbeddedActiveMQ();
    private final ActiveMQConnectionFactory inVm = new ActiveMQConnectionFactory(IN_VM);
    private final ActiveMQXAConnectionFactory inVmXa = new ActiveMQXAConnectionFactory(IN_VM);
    private final Map<String, List<String>> seen = new LinkedHashMap<>();
    private final Connection connection;
    private Duration quiet = Duration.ofMillis(300);

    public JmsDependency(String... queues) {
        this(Settings.broker(), queues);
    }

    public JmsDependency(Settings settings, String... queues) {
        Configuration configuration = new ConfigurationImpl()
                .setPersistenceEnabled(false)
                .setSecurityEnabled(false)
                .setJMXManagementEnabled(false);
        configuration.addAddressSetting("#", new AddressSettings()   // OLDER (Artemis 2.19, Boot 2.7): addAddressesSetting
                .setMaxDeliveryAttempts(settings.maxDeliveryAttempts)
                .setRedeliveryDelay(settings.redeliveryDelayMillis)
                .setDeadLetterAddress(SimpleString.of(settings.deadLetterQueue))   // OLDER: new SimpleString(...)
                .setAutoCreateQueues(true)
                .setAutoCreateAddresses(true)
                .setAutoCreateDeadLetterResources(false));
        List<String> all = new ArrayList<>(List.of(queues));
        if (!all.contains(settings.deadLetterQueue)) {
            all.add(settings.deadLetterQueue);
        }
        try {
            configuration.addAcceptorConfiguration("in-vm", IN_VM);
            broker.setConfiguration(configuration).start();
            for (String queue : all) {
                broker.getActiveMQServer().createQueue(QueueConfiguration.of(queue)   /* OLDER: new QueueConfiguration(queue) */.setAddress(queue).setRoutingType(RoutingType.ANYCAST));
                seen.put(queue, new ArrayList<>());
            }
            connection = inVm.createConnection();
            connection.start();
        } catch (Exception e) {
            throw new IllegalStateException("Could not start the embedded JMS broker", e);
        }
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                connection.close();
                broker.stop();
            } catch (Exception ignored) {
                // the JVM is going away
            }
        }));
    }

    /** How long nothingPublished() watches. Default 300 ms, counted once the app is idle. */
    public JmsDependency lookingAfter(Duration quiet) {
        this.quiet = quiet;
        return this;
    }

    /** The in-VM connection factory the app now uses, for anything the helpers do not cover. */
    public ActiveMQConnectionFactory connectionFactory() {
        return inVm;
    }

    // ---- helpers ----

    /** Puts one text message in the queue where the app consumes it, and waits until the broker has it. */
    public void send(String queue, String body) {
        known(queue);
        try (Session session = connection.createSession(false, Session.AUTO_ACKNOWLEDGE)) {
            MessageProducer producer = session.createProducer(session.createQueue(queue));
            producer.send(session.createTextMessage(body));   // blocks until the broker has it
        } catch (JMSException e) {
            throw new AssertionError("Could not send to " + queue, e);
        }
    }

    /**
     * The bodies of the messages the app sent to this queue during this scenario, once there are at least
     * {@code count}; everything sent so far, oldest first. Fails if that takes longer than the timeout.
     */
    public synchronized List<String> published(String queue, int count) {
        List<String> found = seen.get(known(queue));
        Waiting.until(count + " message(s) from the app on " + queue, () -> {
            receiveInto(queue, 100);
            return found.size() >= count ? null : "got " + found.size() + ": " + found;
        });
        return new ArrayList<>(found);
    }

    /** Waits until the app is idle, then watches briefly, and fails if the app sent anything to this queue during this scenario. */
    public synchronized void nothingPublished(String queue) {
        List<String> found = seen.get(known(queue));
        waitUntilTheAppIsIdle();
        Waiting.staysQuiet(quiet, () -> {
            receiveInto(queue, 50);
            return found.isEmpty() ? null : "Nothing should have been sent to " + queue + ", but the app sent: " + found;
        });
    }

    // ---- for the harness ----

    @Override
    public void pointTheAppAtIt(DynamicPropertyRegistry registry) {
        // Boot would start its own embedded Artemis for an app that uses spring.artemis.*; this one is the broker.
        registry.add("spring.artemis.embedded.enabled", () -> "false");
    }

    @Override
    public void replaceTheAppsBeans(ConfigurableListableBeanFactory beans) {
        String[] names = beans.getBeanNamesForType(jakarta.jms.ConnectionFactory.class, true, false);
        if (names.length == 0) {
            throw new IllegalStateException("The app defines no bean of type ConnectionFactory, so there is nothing to replace."
                    + " If it uses Spring Boot's spring.artemis.* settings, point them at vm://101 instead; if it uses no JMS,"
                    + " take JmsDependency out of Dependencies.");
        }
        for (String name : names) {
            Object replacement = inVm;
            if (beans.isTypeMatch(name, CachingConnectionFactory.class)) {
                replacement = new CachingConnectionFactory(inVm);
            } else if (beans.isTypeMatch(name, XAConnectionFactory.class)) {
                replacement = inVmXa;
            }
            Object chosen = replacement;
            ((AbstractBeanDefinition) beans.getBeanDefinition(name)).setInstanceSupplier(() -> chosen);
        }
    }

    /**
     * Isolation: wait until nothing is being delivered to the app, then empty every queue and check each is
     * empty and still idle. A message the app was handling when the last scenario ended is either finished
     * by then, or put back on the queue by the app's transaction and removed on the next pass.
     */
    @Override
    public synchronized void reset() {
        waitUntilTheAppIsIdle();
        Waiting.until("every queue to be empty and idle", () -> {
            List<String> left = new ArrayList<>();
            for (String name : seen.keySet()) {
                Queue queue = broker.getActiveMQServer().locateQueue(name);
                try {
                    queue.deleteAllReferences();
                } catch (Exception e) {
                    throw new IllegalStateException("Could not empty " + name, e);
                }
                if (queue.getMessageCount() > 0 || queue.getDeliveringCount() > 0) {
                    left.add(name + " has " + queue.getMessageCount() + " waiting and " + queue.getDeliveringCount() + " being delivered");
                }
            }
            return left.isEmpty() ? null : left.toString();
        });
        seen.values().forEach(List::clear);
    }

    /** Per queue: what the scenario has read from it so far, and what is still waiting on it. */
    @Override
    public synchronized String describe() {
        StringBuilder text = new StringBuilder("jms (embedded Artemis, in-VM), messages in this scenario:");
        for (String queue : seen.keySet()) {
            text.append("\n  ").append(queue).append(':');
            seen.get(queue).forEach(body -> text.append("\n    (read) ").append(body));
            try (Session session = connection.createSession(false, Session.AUTO_ACKNOWLEDGE);
                 QueueBrowser browser = session.createBrowser(session.createQueue(queue))) {
                for (Object message : Collections.list(browser.getEnumeration())) {
                    text.append("\n    (still waiting) ").append(((TextMessage) message).getText());
                }
            } catch (JMSException e) {
                text.append("\n    could not look: ").append(e);
            }
        }
        return text.toString();
    }

    // ---- inside ----

    /** Idle: no message is being delivered to a listener of the app, on any queue. */
    /** Waits until the app has finished handling everything already sent to it: for a Then step that checks a message changed nothing. */
    public void waitUntilTheAppIsIdle() {
        Waiting.until("no message to be being delivered to the app", () -> {
            List<String> busy = new ArrayList<>();
            for (String name : seen.keySet()) {
                int delivering = broker.getActiveMQServer().locateQueue(name).getDeliveringCount();
                if (delivering > 0) {
                    busy.add(name + " has " + delivering + " being delivered");
                }
            }
            return busy.isEmpty() ? null : busy.toString();
        });
    }

    private String known(String queue) {
        if (!seen.containsKey(queue)) {
            throw new IllegalArgumentException("JmsDependency was not given queue \"" + queue + "\". It has: " + seen.keySet());
        }
        return queue;
    }

    private void receiveInto(String queue, long waitMillis) {
        try (Session session = connection.createSession(false, Session.AUTO_ACKNOWLEDGE);
             MessageConsumer consumer = session.createConsumer(session.createQueue(queue))) {
            for (jakarta.jms.Message message = consumer.receive(waitMillis); message != null; message = consumer.receiveNoWait()) {
                seen.get(queue).add(((TextMessage) message).getText());
            }
        } catch (JMSException e) {
            throw new AssertionError("Could not read " + queue, e);
        }
    }
}
