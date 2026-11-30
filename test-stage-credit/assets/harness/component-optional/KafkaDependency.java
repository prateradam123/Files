// test-credit harness v2
package com.example.app.component.dependencies;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.ConsumerGroupDescription;
import org.apache.kafka.clients.admin.ConsumerGroupListing;
import org.apache.kafka.clients.admin.MemberDescription;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.ConsumerGroupState;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.kafka.test.EmbeddedKafkaKraftBroker;   // OLDER: delete this import, and import EmbeddedKafkaBroker
import org.springframework.test.context.DynamicPropertyRegistry;

/**
 * The Kafka cluster this app talks to, replaced by an embedded broker in the test's own JVM, on a random port.
 *
 * <p>Optional. Copy it, with Waiting.java, into the dependencies package only for an app that uses Kafka, add a
 * field and a kafka() method to Dependencies, and put it in all().
 *
 * <p>Stands in for: every topic the app reads or writes, whatever container factory or template it uses.
 * At the end of a run the embedded broker may log "Error while writing to checkpoint file" as the JVM removes its
 * temporary folder; that is shutdown noise, not a failure.
 *
 * <p>Replaces no bean: it changes the addresses the app is given. The embedded broker's address goes into
 * spring.kafka.bootstrap-servers and into each app-specific property named with {@link #addressAlsoIn}
 * (an app whose consumer factory reads its own property, such as shipments.kafka.brokers). It also sets
 * spring.kafka.consumer.auto-offset-reset to earliest. A consumer factory that ignores that setting is
 * still safe: send() waits until the app's consumer has been given the topic before it sends.
 * The broker's transaction log is set to one replica (transaction.state.log.replication.factor=1,
 * transaction.state.log.min.isr=1), so an app that publishes in Kafka transactions works.
 *
 * <p>Helpers, the same names as SqsDependency and JmsDependency: send, published, publishedWithKey,
 * nothingPublished. Topics cannot be emptied, so reset() notes where each topic ends and published() reads
 * only after that point. Before it notes that, reset() waits until the app is idle: every consumer group
 * has no lag (committed offset against end offset, per partition the group holds) and none is rebalancing;
 * then until no topic has grown for half a second, which covers an event the app sent asynchronously just
 * before it finished (that second wait happens only if some topic grew during the scenario, so a scenario
 * that sent nothing does not pay for it). So a message a previous scenario caused cannot arrive in the next
 * one. nothingPublished() waits for the same idleness before it looks. describe() reports every message on
 * every topic, with its key, for the failure report.
 *
 * <p>Needs, at test scope: spring-kafka-test and awaitility (the app has spring-kafka). Run on: Spring Boot
 * 3.4.1, spring-kafka and spring-kafka-test 3.3.1, kafka-clients 3.8.1, Awaitility 4.2.2, Java 21.
 * Not run, and believed to differ: {@code EmbeddedKafkaKraftBroker} does not exist before spring-kafka-test
 * 3.1 (Spring Boot 3.2). On Boot 2.7, 3.0 or 3.1, change the two lines marked OLDER to
 * {@code new EmbeddedKafkaBroker(1, true, 1, topics)} (ZooKeeper-based, same jar) and drop the Kraft import;
 * the broker properties then go in the same way. On kafka-clients older than 3.3 replace
 * {@code ConsumerGroupState} with the state's string name. Java 11 compiles it as it is.
 *
 * <p>ADAPT: list in the constructor every topic the app reads or writes, and call addressAlsoIn for each
 * property the app takes its own Kafka address from. If the app sets security options in a custom factory,
 * they apply to the embedded broker too: it speaks PLAINTEXT only.
 */
public final class KafkaDependency implements Dependency {

    private final EmbeddedKafkaKraftBroker broker;   // OLDER: EmbeddedKafkaBroker
    private final List<String> topics;
    private final List<String> addressProperties = new ArrayList<>();
    private final KafkaProducer<String, String> producer;
    private final KafkaConsumer<String, String> reader;
    private final Admin admin;
    private final Map<TopicPartition, Long> startOfScenario = new HashMap<>();
    private Duration quiet = Duration.ofMillis(300);

    public KafkaDependency(String... topics) {
        this.topics = List.of(topics);
        // one partition, so messages are handled in the order sent
        broker = new EmbeddedKafkaKraftBroker(1, 1, topics);   // OLDER: new EmbeddedKafkaBroker(1, true, 1, topics)
        broker.brokerProperty("transaction.state.log.replication.factor", "1");
        broker.brokerProperty("transaction.state.log.min.isr", "1");
        broker.afterPropertiesSet();
        String address = broker.getBrokersAsString();
        producer = new KafkaProducer<>(Map.of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, address,
                ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
                ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class));
        // A reader that never joins a group: it is told where to read, so it cannot disturb the app's consumers.
        reader = new KafkaConsumer<>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, address,
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false));
        admin = Admin.create(Map.of("bootstrap.servers", address));
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            producer.close(Duration.ofSeconds(2));
            reader.close(Duration.ofSeconds(2));
            admin.close(Duration.ofSeconds(2));
            broker.destroy();
        }));
        noteWhereTopicsEnd();
    }

    /** Also gives the app the broker's address in this property: addressAlsoIn("shipments.kafka.brokers"). Call it as many times as needed. */
    public KafkaDependency addressAlsoIn(String property) {
        addressProperties.add(property);
        return this;
    }

    /** How long nothingPublished() waits before it looks. Default 300 ms, counted once the app is idle. */
    public KafkaDependency lookingAfter(Duration quiet) {
        this.quiet = quiet;
        return this;
    }

    /** A plain Kafka producer pointed at the broker. Use it the normal way: producer().send(...). */
    public KafkaProducer<String, String> producer() {
        return producer;
    }

    /** The broker's address, host:port. */
    public String brokers() {
        return broker.getBrokersAsString();
    }

    // ---- helpers ----

    /** Puts one message, with no key, where the app consumes it, and waits until the broker has it. */
    public void send(String topic, String body) {
        send(topic, null, body);
    }

    /** Puts one message with this key where the app consumes it, and waits until the broker has it. */
    public synchronized void send(String topic, String key, String body) {
        knownTopic(topic);
        Waiting.until("a consumer in the app to be given topic " + topic
                + ". Is there a listener on it, and is its container factory started?",
                () -> someConsumerHas(topic) ? null : "no group holds " + topic);
        try {
            producer.send(new ProducerRecord<>(topic, key, body)).get(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new AssertionError("Could not send to " + topic, e);
        }
    }

    /**
     * The bodies of the messages the app sent to this topic during this scenario, once there are at least
     * {@code count}; everything sent so far, oldest first. Fails if that takes longer than the timeout.
     */
    public synchronized List<String> published(String topic, int count) {
        return bodies(read(topic, record -> true, count));
    }

    /** Same as published, but only the messages with this key. */
    public synchronized List<String> publishedWithKey(String topic, String key, int count) {
        return bodies(read(topic, record -> Objects.equals(key, record.key()), count));
    }

    /** Waits briefly, then fails if the app sent anything to this topic during this scenario. */
    public synchronized void nothingPublished(String topic) {
        waitUntilTheAppIsIdle();
        Waiting.staysQuiet(quiet, () -> {
            List<ConsumerRecord<String, String>> found = fetch(topic, record -> true, 0, Duration.ofSeconds(2));
            return found.isEmpty() ? null : "Nothing should have been sent to " + topic + ", but the app sent: " + bodies(found);
        });
    }

    // ---- for the harness ----

    @Override
    public void pointTheAppAtIt(DynamicPropertyRegistry registry) {
        registry.add("spring.kafka.bootstrap-servers", broker::getBrokersAsString);
        addressProperties.forEach(property -> registry.add(property, broker::getBrokersAsString));
        // A consumer group starts after the first message may already be on the topic; "latest" would miss it.
        registry.add("spring.kafka.consumer.auto-offset-reset", () -> "earliest");
    }

    /**
     * Isolation. A topic cannot be emptied, so this does three things, in order:
     * 1. waits until the app is idle: every consumer group has no lag on the partitions it holds, and none
     *    is rebalancing, so the app has finished with every message of the last scenario, including the
     *    ones it sent on to its dead-letter topic and the offsets it commits after each;
     * 2. waits until no topic has grown for half a second, which covers an event the app sent
     *    asynchronously just before it was done;
     * 3. notes where each topic ends. published() reads only after that point.
     */
    @Override
    public synchronized void reset() {
        waitUntilTheAppIsIdle();
        if (!endOffsets().equals(startOfScenario)) {
            // Something was sent during the last scenario: let anything the app does in reaction finish first.
            Waiting.untilUnchangedFor("the topics to stop growing", Duration.ofMillis(200), this::endOffsets);
        }
        startOfScenario.clear();
        startOfScenario.putAll(endOffsets());
    }

    /** Every message on every topic since the scenario began, the app's and the steps' alike, with its key. */
    @Override
    public synchronized String describe() {
        StringBuilder text = new StringBuilder("kafka (embedded broker at " + brokers() + "), messages since the scenario began:");
        for (String topic : topics) {
            text.append("\n  ").append(topic).append(':');
            List<ConsumerRecord<String, String>> records = fetch(topic, r -> true, 0, Duration.ofSeconds(1));
            if (records.isEmpty()) {
                text.append(" none");
            }
            for (ConsumerRecord<String, String> record : records) {
                text.append("\n    [key=").append(record.key()).append("] ").append(record.value());
            }
        }
        return text.toString();
    }

    /** Waits until the app has finished handling everything already sent to it: for a Then step that checks a message changed nothing. */
    public void waitUntilTheAppIsIdle() {
        Waiting.until("every consumer group of the app to have handled all its messages", () -> {
            List<String> behind = lagging();
            return behind.isEmpty() ? null : behind.toString();
        });
    }

    // ---- inside ----

    private void noteWhereTopicsEnd() {
        startOfScenario.putAll(endOffsets());
    }

    private List<TopicPartition> partitionsOf(String topic) {
        knownTopic(topic);
        return reader.partitionsFor(topic).stream().map(p -> new TopicPartition(topic, p.partition())).collect(Collectors.toList());
    }

    private void knownTopic(String topic) {
        if (!topics.contains(topic)) {
            throw new IllegalArgumentException("KafkaDependency was not given topic \"" + topic + "\". It has: " + topics);
        }
    }

    private Map<TopicPartition, Long> endOffsets() {
        List<TopicPartition> all = topics.stream().flatMap(topic -> partitionsOf(topic).stream()).collect(Collectors.toList());
        return new HashMap<>(reader.endOffsets(all));
    }

    private List<ConsumerRecord<String, String>> read(String topic, Predicate<ConsumerRecord<String, String>> wanted, int count) {
        List<ConsumerRecord<String, String>> found = fetch(topic, wanted, count, Waiting.TIMEOUT);
        if (found.size() < count) {
            throw new AssertionError("Expected " + count + " message(s) from the app on " + topic + " within " + Waiting.TIMEOUT.toSeconds()
                    + " seconds, but there were " + found.size() + ": " + bodies(found));
        }
        return found;
    }

    /** Reads this scenario's part of the topic until it has {@code count} wanted records and has reached the end, or time is up. */
    private List<ConsumerRecord<String, String>> fetch(String topic, Predicate<ConsumerRecord<String, String>> wanted, int count, Duration wait) {
        List<TopicPartition> partitions = partitionsOf(topic);
        reader.assign(partitions);
        partitions.forEach(tp -> reader.seek(tp, startOfScenario.getOrDefault(tp, 0L)));
        List<ConsumerRecord<String, String>> found = new ArrayList<>();
        long until = System.nanoTime() + wait.toNanos();
        do {
            reader.poll(Duration.ofMillis(100)).forEach(record -> {
                if (wanted.test(record)) {
                    found.add(record);
                }
            });
            Map<TopicPartition, Long> ends = reader.endOffsets(partitions);
            boolean atTheEnd = partitions.stream().allMatch(tp -> reader.position(tp) >= ends.get(tp));
            if (atTheEnd && found.size() >= count) {
                break;
            }
        } while (System.nanoTime() < until);
        return found;
    }

    private static List<String> bodies(List<ConsumerRecord<String, String>> records) {
        return records.stream().map(ConsumerRecord::value).collect(Collectors.toList());
    }

    /** Is some consumer of the app holding a partition of this topic right now? */
    private boolean someConsumerHas(String topic) {
        try {
            return groups().stream().flatMap(group -> group.members().stream())
                    .anyMatch(member -> member.assignment().topicPartitions().stream().anyMatch(tp -> tp.topic().equals(topic)));
        } catch (Exception e) {
            return false;
        }
    }

    /** Every partition an app consumer holds that is behind, or a note that a group is rebalancing. */
    private List<String> lagging() {
        List<String> behind = new ArrayList<>();
        try {
            for (ConsumerGroupDescription group : groups()) {
                if (group.state() == ConsumerGroupState.PREPARING_REBALANCE || group.state() == ConsumerGroupState.COMPLETING_REBALANCE) {
                    behind.add(group.groupId() + " is rebalancing");
                    continue;
                }
                Set<TopicPartition> held = new HashSet<>();
                for (MemberDescription member : group.members()) {
                    held.addAll(member.assignment().topicPartitions());
                }
                Map<TopicPartition, OffsetAndMetadata> committed = admin.listConsumerGroupOffsets(group.groupId())
                        .partitionsToOffsetAndMetadata().get(10, TimeUnit.SECONDS);
                Map<TopicPartition, Long> ends = reader.endOffsets(held);
                Map<TopicPartition, Long> beginnings = reader.beginningOffsets(held);
                for (TopicPartition tp : held) {
                    OffsetAndMetadata done = committed.get(tp);
                    long position = done != null ? done.offset() : beginnings.get(tp);
                    if (position < ends.get(tp)) {
                        behind.add(group.groupId() + " " + tp + " at " + position + " of " + ends.get(tp));
                    }
                }
            }
        } catch (Exception e) {
            behind.add("could not ask the broker: " + e);
        }
        return behind;
    }

    private List<ConsumerGroupDescription> groups() throws Exception {
        List<String> ids = admin.listConsumerGroups().all().get(10, TimeUnit.SECONDS).stream()
                .map(ConsumerGroupListing::groupId).collect(Collectors.toList());
        if (ids.isEmpty()) {
            return List.of();
        }
        return new ArrayList<>(admin.describeConsumerGroups(ids).all().get(10, TimeUnit.SECONDS).values());
    }
}
