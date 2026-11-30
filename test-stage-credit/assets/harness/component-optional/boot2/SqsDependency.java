// test-credit harness v2
package com.example.app.component.dependencies;

import com.amazonaws.auth.AWSStaticCredentialsProvider;
import com.amazonaws.auth.BasicAWSCredentials;
import com.amazonaws.client.builder.AwsClientBuilder.EndpointConfiguration;
import com.amazonaws.services.sqs.AmazonSQSAsync;
import com.amazonaws.services.sqs.AmazonSQSAsyncClientBuilder;
import com.amazonaws.services.sqs.model.CreateQueueRequest;
import com.amazonaws.services.sqs.model.Message;
import com.amazonaws.services.sqs.model.ReceiveMessageRequest;
import com.amazonaws.services.sqs.model.SendMessageRequest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.elasticmq.rest.sqs.SQSRestServer;
import org.elasticmq.rest.sqs.SQSRestServerBuilder;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.test.context.DynamicPropertyRegistry;

/**
 * SPRING BOOT 2.x VERSION: for an app on Spring Cloud AWS 2.x (io.awspring.cloud 2.x or
 * org.springframework.cloud spring-cloud-aws 2.x), which uses AWS SDK v1 and an AmazonSQSAsync client with
 * {@code @SqsListener} and {@code QueueMessagingTemplate}. An app on Spring Cloud AWS 3 (AWS SDK v2,
 * SqsAsyncClient) uses ../SqsDependency.java instead. Copy only one of the two, named SqsDependency.java.
 *
 * <p>The SQS queues this app reads from and writes to, replaced by ElasticMQ, a small SQS-compatible server
 * that runs inside the test's own JVM on a random port. Copy it, with Waiting.java, into the dependencies
 * package, add a field and an sqs() method to Dependencies, and put it in all().
 *
 * <p>Replaces: every AmazonSQSAsync bean, by type, with a v1 client pointed at ElasticMQ (dummy credentials).
 * The app's listeners and QueueMessagingTemplate are kept and run on the replaced client. It also sets
 * cloud.aws.region.static and static credentials, so Spring Cloud AWS 2's auto-configuration neither looks for
 * an EC2 region nor for real credentials, and puts ElasticMQ's address in each property named with
 * {@link #endpointAlsoIn} (an app that builds its own client from a property of its own).
 *
 * <p>Queues: give each as a name, or as {@code queue("orders").redrivenTo("orders-dlq", 3)} to mirror what
 * production relies on: a redrive policy to a dead-letter queue (name that queue as well), a visibility
 * timeout, and FIFO (a name ending in .fifo, with content-based deduplication).
 *
 * <p>Helpers, the same names as the other messaging stand-ins: send, published, nothingPublished,
 * waitUntilTheAppIsIdle. reset() waits until the app is idle, purges every queue and checks it is empty.
 * Do not call published() on a queue the app itself reads from: it would compete with the app's listener.
 *
 * <p>Needs, at test scope: {@code org.elasticmq:elasticmq-rest-sqs_2.13} (1.6.11 ran here) and awaitility. Ran
 * on Spring Boot 2.7.18, Spring Cloud AWS 2.4.4, Java 17 and 21. Java 11 needs ElasticMQ 1.3 or later.
 *
 * <p>ADAPT: list every queue the app reads or writes in the constructor, and call endpointAlsoIn for each
 * property the app reads an SQS endpoint from.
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

    private static final String NOT_VISIBLE = "ApproximateNumberOfMessagesNotVisible";
    private static final String DELAYED = "ApproximateNumberOfMessagesDelayed";
    private static final String VISIBLE = "ApproximateNumberOfMessages";

    private final SQSRestServer server;
    private final String endpoint;
    private final Map<String, Queue> queues = new LinkedHashMap<>();
    private final Map<String, String> urls = new LinkedHashMap<>();
    private final Map<String, List<String>> seen = new LinkedHashMap<>();
    private final AmazonSQSAsync admin;
    private Duration quiet = Duration.ofMillis(300);
    private final List<String> endpointProperties = new ArrayList<>();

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
        admin = client("us-east-1");
        for (Queue queue : queues) {
            Map<String, String> attributes = new LinkedHashMap<>();
            if (queue.name.endsWith(".fifo")) {
                attributes.put("FifoQueue", "true");
                attributes.put("ContentBasedDeduplication", "true");
            }
            if (queue.visibilityTimeout != null) {
                attributes.put("VisibilityTimeout", String.valueOf(queue.visibilityTimeout.getSeconds()));
            }
            urls.put(queue.name, admin.createQueue(new CreateQueueRequest(queue.name).withAttributes(attributes)).getQueueUrl());
        }
        for (Queue queue : queues) {   // dead-letter queues exist by now
            if (queue.deadLetterQueue != null) {
                String arn = admin.getQueueAttributes(urlOf(queue.deadLetterQueue), List.of("QueueArn")).getAttributes().get("QueueArn");
                admin.setQueueAttributes(urls.get(queue.name), Map.of("RedrivePolicy",
                        "{\"deadLetterTargetArn\":\"" + arn + "\",\"maxReceiveCount\":\"" + queue.maxReceives + "\"}"));
            }
        }
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            admin.shutdown();
            server.stopAndWait();
        }));
    }

    /** Also put ElasticMQ's address in a property the app reads its own SQS endpoint from. */
    public SqsDependency endpointAlsoIn(String property) {
        endpointProperties.add(property);
        return this;
    }

    /** How long nothingPublished() watches. Default 300 ms, counted once the app is idle. */
    public SqsDependency lookingAfter(Duration quiet) {
        this.quiet = quiet;
        return this;
    }

    /** A client pointed at ElasticMQ, for anything the helpers do not cover. */
    public AmazonSQSAsync client() {
        return admin;
    }

    /** ElasticMQ's address, http://localhost:port. */
    public String endpoint() {
        return endpoint;
    }

    // ---- helpers ----

    /** Puts one message in the queue where the app consumes it, and waits until the queue has it. */
    public void send(String queue, String body) {
        SendMessageRequest request = new SendMessageRequest(urlOf(queue), body);
        if (queue.endsWith(".fifo")) {
            request.withMessageGroupId("harness").withMessageDeduplicationId(UUID.randomUUID().toString());
        }
        admin.sendMessage(request);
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
        registry.add("cloud.aws.region.static", () -> "us-east-1");
        registry.add("cloud.aws.region.auto", () -> false);
        registry.add("cloud.aws.stack.auto", () -> false);
        registry.add("cloud.aws.credentials.access-key", () -> "test");
        registry.add("cloud.aws.credentials.secret-key", () -> "test");
        for (String property : endpointProperties) {
            registry.add(property, () -> endpoint);
        }
    }

    @Override
    public void replaceTheAppsBeans(ConfigurableListableBeanFactory beans) {
        Dependency.replaceBeansOfType(beans, AmazonSQSAsync.class, client("us-east-1"));
    }

    /** Isolation: wait until nothing is in flight, then purge every queue until every queue is empty. */
    @Override
    public synchronized void reset() {
        waitUntilTheAppIsIdle();
        Waiting.until("every queue to be empty after a purge", () -> {
            List<String> left = new ArrayList<>();
            for (String queue : queues.keySet()) {
                admin.purgeQueue(new com.amazonaws.services.sqs.model.PurgeQueueRequest(urls.get(queue)));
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
            // look without taking: a received message with visibility timeout 0 is straight back on the queue
            admin.receiveMessage(new ReceiveMessageRequest(urls.get(queue)).withMaxNumberOfMessages(10).withVisibilityTimeout(0))
                    .getMessages().forEach(message -> text.append("\n    (still waiting) ").append(message.getBody()));
        }
        return text.toString();
    }

    // ---- inside ----

    /** Waits until the app has finished handling everything already sent to it: for a Then step that checks a message changed nothing. */
    public void waitUntilTheAppIsIdle() {
        Waiting.until("no message of the app to be in flight on any queue", () -> {
            List<String> busy = new ArrayList<>();
            for (String queue : queues.keySet()) {
                Map<String, Integer> counts = counts(queue);
                int inFlight = counts.get(NOT_VISIBLE) + counts.get(DELAYED);
                if (inFlight > 0) {
                    busy.add(queue + " has " + inFlight + " in flight");
                }
            }
            return busy.isEmpty() ? null : busy.toString();
        });
    }

    private Map<String, Integer> counts(String queue) {
        Map<String, String> raw = admin.getQueueAttributes(urls.get(queue), List.of(VISIBLE, NOT_VISIBLE, DELAYED)).getAttributes();
        Map<String, Integer> counts = new LinkedHashMap<>();
        raw.forEach((name, value) -> counts.put(name, Integer.parseInt(value)));
        return counts;
    }

    private AmazonSQSAsync client(String region) {
        return AmazonSQSAsyncClientBuilder.standard()
                .withEndpointConfiguration(new EndpointConfiguration(endpoint, region))
                .withCredentials(new AWSStaticCredentialsProvider(new BasicAWSCredentials("test", "test")))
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
        List<Message> messages = admin.receiveMessage(new ReceiveMessageRequest(url)
                .withMaxNumberOfMessages(10).withWaitTimeSeconds(waitSeconds)).getMessages();
        for (Message message : messages) {
            seen.get(queue).add(message.getBody());
            admin.deleteMessage(url, message.getReceiptHandle());
        }
    }
}
