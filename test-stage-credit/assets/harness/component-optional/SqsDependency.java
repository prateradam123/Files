// test-credit harness v2
package com.example.app.component.dependencies;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.elasticmq.rest.sqs.SQSRestServer;
import org.elasticmq.rest.sqs.SQSRestServerBuilder;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.core.env.Environment;
import org.springframework.test.context.DynamicPropertyRegistry;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sqs.SqsAsyncClient;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;

/**
 * The SQS queues this app reads from and writes to, replaced by ElasticMQ, a small SQS-compatible server
 * that runs inside the test's own JVM on a random port.
 *
 * <p>Optional. Copy it, with Waiting.java, into the dependencies package only for an app that uses SQS, add a
 * field and an sqs() method to Dependencies, and put it in all().
 *
 * <p>Stands in for: Amazon SQS. There are two ways the app can be pointed at it, and both are set up:
 * <br>1. The app relies on Spring Cloud AWS auto-configuration (it defines no SqsAsyncClient of its own):
 * pointTheAppAtIt sets spring.cloud.aws.sqs.endpoint, static credentials (spring.cloud.aws.credentials.*) and
 * spring.cloud.aws.region.static, and no bean is replaced. Ran on an app with no client of its own (FIFO).
 * <br>2. The app defines its own {@code SqsAsyncClient} bean (a region or endpoint of its own, as a real team
 * would): replaceTheAppsBeans replaces every such bean, by type, with a client pointed at ElasticMQ (dummy
 * credentials, endpoint override). This path is the one run here. The app's own
 * {@code SqsMessageListenerContainerFactory}, listeners and {@code SqsTemplate} are kept: they are built on
 * the replaced client and run unchanged. If the app defines no such bean, nothing is replaced (path 1).
 * The client's region is the value of the property named with {@link #regionFrom}, else
 * spring.cloud.aws.region.static, else us-east-1.
 *
 * <p>Queues: give each as a name, or as {@code queue("orders").redrivenTo("orders-dlq", 3)} to mirror what
 * production relies on: a redrive policy to a dead-letter queue (name that queue as well), a visibility
 * timeout, and FIFO (a name ending in .fifo, with content-based deduplication). Settings the app does not
 * rely on can be left out.
 *
 * <p>Helpers, the same names as KafkaDependency and JmsDependency: send, published, nothingPublished.
 * reset() first waits until the app is idle (no message in flight on any queue: a message the app is
 * handling comes back after the visibility timeout if it fails), then purges every queue and checks every
 * queue is empty, and forgets what the last scenario read. nothingPublished() waits for the same idleness
 * first. Do not call published() on a queue the app itself reads from: it would compete with the app's listener.
 * describe() reports, per queue, what the scenario has read so far and what is still waiting, without taking it.
 *
 * <p>Needs, at test scope: {@code org.elasticmq:elasticmq-rest-sqs_2.13} (run with 1.6.11; Scala 2.13 and
 * Pekko come with it) and awaitility. The app has the AWS SDK's sqs module already. Run on: Spring Boot
 * 3.4.1, Spring Cloud AWS 3.3.0 and 3.2.1 (FIFO queues included, in a multi-module build), AWS SDK 2.29,
 * Awaitility 4.2.2, Java 21. An app on Spring Cloud AWS 2.x (Boot 2.7, AWS SDK v1, AmazonSQSAsync) uses
 * boot2/SqsDependency.java in place of this file.
 * Java 11 works with ElasticMQ 1.3 and later.
 *
 * <p>ADAPT: list every queue the app reads or writes in the constructor, and the property its region comes
 * from if it has one of its own.
 */
public final class SqsDependency implements Dependency {

    /** One queue, as production has it. */
    public static final class Queue {

        private final String name;
        private String deadLetterQueue;
        private int maxReceives;
        private Duration visibilityTimeout;

        private Queue(String name) {
            this.name = name;
        }

        /** After {@code maxReceives} failed receives a message moves to this queue, which must be listed as well. */
        public Queue redrivenTo(String deadLetterQueue, int maxReceives) {
            this.deadLetterQueue = deadLetterQueue;
            this.maxReceives = maxReceives;
            return this;
        }

        /** The time a received message stays hidden before it comes back. */
        public Queue visibilityTimeout(Duration timeout) {
            this.visibilityTimeout = timeout;
            return this;
        }
    }

    public static Queue queue(String name) {
        return new Queue(name);
    }

    private final SQSRestServer server;
    private final String endpoint;
    private final Map<String, Queue> queues = new LinkedHashMap<>();
    private final Map<String, String> urls = new LinkedHashMap<>();
    private final Map<String, List<String>> seen = new LinkedHashMap<>();
    private final SqsAsyncClient admin;
    private String regionProperty;
    private Duration quiet = Duration.ofMillis(300);

    public SqsDependency(String... queues) {
        this(java.util.Arrays.stream(queues).map(SqsDependency::queue).toArray(Queue[]::new));
    }

    public SqsDependency(Queue... queues) {
        for (Queue queue : queues) {
            this.queues.put(queue.name, queue);
            seen.put(queue.name, new ArrayList<>());
        }
        server = SQSRestServerBuilder.withDynamicPort().withInterface("localhost").start();
        endpoint = "http://localhost:" + server.waitUntilStarted().localAddress().getPort();
        admin = client(Region.US_EAST_1);
        for (Queue queue : queues) {
            Map<QueueAttributeName, String> attributes = new LinkedHashMap<>();
            if (queue.name.endsWith(".fifo")) {
                attributes.put(QueueAttributeName.FIFO_QUEUE, "true");
                attributes.put(QueueAttributeName.CONTENT_BASED_DEDUPLICATION, "true");
            }
            if (queue.visibilityTimeout != null) {
                attributes.put(QueueAttributeName.VISIBILITY_TIMEOUT, String.valueOf(queue.visibilityTimeout.toSeconds()));
            }
            urls.put(queue.name, admin.createQueue(request -> request.queueName(queue.name).attributes(attributes)).join().queueUrl());
        }
        for (Queue queue : queues) {   // dead-letter queues exist by now
            if (queue.deadLetterQueue != null) {
                String arn = admin.getQueueAttributes(request -> request.queueUrl(urlOf(queue.deadLetterQueue))
                        .attributeNames(QueueAttributeName.QUEUE_ARN)).join().attributes().get(QueueAttributeName.QUEUE_ARN);
                admin.setQueueAttributes(request -> request.queueUrl(urls.get(queue.name)).attributes(Map.of(
                        QueueAttributeName.REDRIVE_POLICY,
                        "{\"deadLetterTargetArn\":\"" + arn + "\",\"maxReceiveCount\":\"" + queue.maxReceives + "\"}"))).join();
            }
        }
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            admin.close();
            server.stopAndWait();
        }));
    }

    /** The app keeps its region in this property: regionFrom("shipments.sqs.region"). */
    public SqsDependency regionFrom(String property) {
        this.regionProperty = property;
        return this;
    }

    /** How long nothingPublished() watches. Default 300 ms, counted once the app is idle. */
    public SqsDependency lookingAfter(Duration quiet) {
        this.quiet = quiet;
        return this;
    }

    /** A client pointed at ElasticMQ, for anything the helpers do not cover. */
    public SqsAsyncClient client() {
        return admin;
    }

    /** ElasticMQ's address, http://localhost:port. */
    public String endpoint() {
        return endpoint;
    }

    // ---- helpers ----

    /** Puts one message in the queue where the app consumes it, and waits until the queue has it. */
    public void send(String queue, String body) {
        String url = urlOf(queue);
        admin.sendMessage(request -> {
            request.queueUrl(url).messageBody(body);
            if (queue.endsWith(".fifo")) {
                request.messageGroupId("harness").messageDeduplicationId(UUID.randomUUID().toString());
            }
        }).join();
    }

    /**
     * The bodies of the messages the app sent to this queue during this scenario, once there are at least
     * {@code count}; everything sent so far, oldest first. Fails if that takes longer than the timeout.
     */
    public synchronized List<String> published(String queue, int count) {
        List<String> found = seen.get(known(queue));
        Waiting.until(count + " message(s) from the app on " + queue, () -> {
            receiveInto(queue, 1);
            return found.size() >= count ? null : "got " + found.size() + ": " + found;
        });
        return new ArrayList<>(found);
    }

    /** Waits until the app is idle, then watches briefly, and fails if the app sent anything to this queue during this scenario. */
    public synchronized void nothingPublished(String queue) {
        List<String> found = seen.get(known(queue));
        waitUntilTheAppIsIdle();
        Waiting.staysQuiet(quiet, () -> {
            receiveInto(queue, 0);
            return found.isEmpty() ? null : "Nothing should have been sent to " + queue + ", but the app sent: " + found;
        });
    }

    // ---- for the harness ----

    @Override
    public void pointTheAppAtIt(DynamicPropertyRegistry registry) {
        registry.add("spring.cloud.aws.sqs.endpoint", () -> endpoint);
        registry.add("spring.cloud.aws.credentials.access-key", () -> "test");
        registry.add("spring.cloud.aws.credentials.secret-key", () -> "test");
        registry.add("spring.cloud.aws.region.static", () -> "us-east-1");
    }

    @Override
    public void replaceTheAppsBeans(ConfigurableListableBeanFactory beans) {
        if (beans.getBeanNamesForType(SqsAsyncClient.class, true, false).length == 0) {
            return;   // path 1: the app uses Spring Cloud AWS's own client, which the properties above point here
        }
        Environment environment = beans.getBean(Environment.class);
        String region = regionProperty == null ? null : environment.getProperty(regionProperty);
        if (region == null) {
            region = environment.getProperty("spring.cloud.aws.region.static", "us-east-1");
        }
        Dependency.replaceBeansOfType(beans, SqsAsyncClient.class, client(Region.of(region)));
    }

    /** Isolation: wait until nothing is in flight, then purge every queue until every queue is empty. */
    @Override
    public synchronized void reset() {
        waitUntilTheAppIsIdle();
        Waiting.until("every queue to be empty after a purge", () -> {
            List<String> left = new ArrayList<>();
            for (String queue : queues.keySet()) {
                admin.purgeQueue(request -> request.queueUrl(urls.get(queue))).join();
                int count = counts(queue).values().stream().mapToInt(Integer::intValue).sum();
                if (count > 0) {
                    left.add(queue + " has " + count);
                }
            }
            return left.isEmpty() ? null : left.toString();
        });
        seen.values().forEach(List::clear);
    }

    /** Per queue: what the scenario has read from it so far, and what is still waiting on it. */
    @Override
    public synchronized String describe() {
        StringBuilder text = new StringBuilder("sqs (ElasticMQ at " + endpoint + "), messages in this scenario:");
        for (String queue : queues.keySet()) {
            text.append("\n  ").append(queue).append(':');
            seen.get(queue).forEach(body -> text.append("\n    (read) ").append(body));
            // look without taking: a received message with no visibility timeout is straight back on the queue
            admin.receiveMessage(request -> request.queueUrl(urls.get(queue)).maxNumberOfMessages(10).visibilityTimeout(0)).join()
                    .messages().forEach(message -> text.append("\n    (still waiting) ").append(message.body()));
        }
        return text.toString();
    }

    // ---- inside ----

    /** Waits until the app has finished handling everything already sent to it: for a Then step that checks a message changed nothing. */
    public void waitUntilTheAppIsIdle() {
        Waiting.until("no message of the app to be in flight on any queue", () -> {
            List<String> busy = new ArrayList<>();
            for (String queue : queues.keySet()) {
                Map<QueueAttributeName, Integer> counts = counts(queue);
                int inFlight = counts.get(QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES_NOT_VISIBLE)
                        + counts.get(QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES_DELAYED);
                if (inFlight > 0) {
                    busy.add(queue + " has " + inFlight + " in flight");
                }
            }
            return busy.isEmpty() ? null : busy.toString();
        });
    }

    private Map<QueueAttributeName, Integer> counts(String queue) {
        Map<QueueAttributeName, String> raw = admin.getQueueAttributes(request -> request.queueUrl(urls.get(queue))
                .attributeNames(QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES,
                        QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES_NOT_VISIBLE,
                        QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES_DELAYED)).join().attributes();
        Map<QueueAttributeName, Integer> counts = new LinkedHashMap<>();
        raw.forEach((name, value) -> counts.put(name, Integer.parseInt(value)));
        return counts;
    }

    private SqsAsyncClient client(Region region) {
        return SqsAsyncClient.builder()
                .region(region)
                .endpointOverride(URI.create(endpoint))
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test")))
                .build();
    }

    private String known(String queue) {
        urlOf(queue);
        return queue;
    }

    private String urlOf(String queue) {
        String url = urls.get(queue);
        if (url == null) {
            throw new IllegalArgumentException("SqsDependency was not given queue \"" + queue + "\". It has: " + queues.keySet());
        }
        return url;
    }

    /** Takes what is on the queue now, long-polling up to {@code waitSeconds} for something, and removes it from the queue. */
    private void receiveInto(String queue, int waitSeconds) {
        String url = urls.get(queue);
        List<Message> messages = admin.receiveMessage(request -> request.queueUrl(url)
                .maxNumberOfMessages(10).waitTimeSeconds(waitSeconds)).join().messages();
        for (Message message : messages) {
            seen.get(queue).add(message.body());
            admin.deleteMessage(request -> request.queueUrl(url).receiptHandle(message.receiptHandle())).join();
        }
    }
}
