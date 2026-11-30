// test-credit harness v2
package com.example.app.component.dependencies;

import io.lettuce.core.RedisClient;
import io.lettuce.core.api.sync.RedisCommands;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import java.util.ArrayList;
import java.util.List;
import org.springframework.test.context.DynamicPropertyRegistry;
import redis.embedded.RedisServer;

/**
 * The app's Redis, replaced by a real redis-server started on a random port from the binary that the
 * com.github.codemonstur:embedded-redis jar carries (Redis 6.2, for Linux and macOS on x86-64 and ARM). It comes
 * from Maven Central like any library: nothing else is downloaded, no Docker. The app's caches, counters and
 * expiries run their real Redis commands.
 *
 * <p>Optional. Copy it into the dependencies package only for an app that uses Redis, add a field and a redis()
 * method to Dependencies, and put it in all(). Test dependency: com.github.codemonstur:embedded-redis (1.4.3 ran
 * here, Boot 3.4, as root). The app's Redis client (Lettuce, Spring Boot's default) is used to talk to it.
 *
 * <p>Replaces no bean: it gives the app a new address in spring.data.redis.url (which wins over host and port),
 * and in each app-specific property named with {@link #addressAlsoIn}. TLS is switched off for the run
 * (spring.data.redis.ssl.enabled=false), as the local server speaks plain text. A Redis Cluster or Sentinel
 * set-up is not imitated: the app is pointed at one plain server; if its configuration code insists on cluster
 * mode, add the property that turns that off to ComponentTestConfiguration, with a comment.
 * reset() deletes every key, which also empties the app's Redis-backed Spring caches.
 *
 * <p>OLDER: Spring Boot 2.x reads spring.redis.url and spring.redis.ssl; change the two property names.
 */
public final class RedisDependency implements Dependency {

    private final int port = freePort();
    private final RedisServer server;
    private final RedisClient client;
    private final RedisCommands<String, String> commands;
    private final List<String> addressProperties = new ArrayList<>();

    public RedisDependency() {
        try {
            server = RedisServer.newRedisServer().port(port).bind("127.0.0.1")
                    .setting("save \"\"").setting("appendonly no").build();
            server.start();
        } catch (IOException e) {
            throw new UncheckedIOException("Could not start the embedded Redis", e);
        }
        client = RedisClient.create(url());
        commands = client.connect().sync();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                client.shutdown();
                server.stop();
            } catch (IOException | RuntimeException ignored) {
                // the JVM is ending
            }
        }, "component-redis-stop"));
    }

    private static int freePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private String url() {
        return "redis://127.0.0.1:" + port;
    }

    /** Also put the address in a property the app reads its own Redis URL from. */
    public RedisDependency addressAlsoIn(String property) {
        addressProperties.add(property);
        return this;
    }

    /** Plain Redis commands on the server the app uses, for Given and Then steps (get, ttl, set, keys). */
    public RedisCommands<String, String> commands() {
        return commands;
    }

    @Override
    public void pointTheAppAtIt(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.url", this::url);
        registry.add("spring.data.redis.ssl.enabled", () -> false);
        for (String property : addressProperties) {
            registry.add(property, this::url);
        }
    }

    @Override
    public void reset() {
        commands.flushall();
    }

    @Override
    public String describe() {
        StringBuilder text = new StringBuilder("Redis keys, up to 50, with seconds to live (-1 means never expires):");
        try {
            commands.keys("*").stream().sorted().limit(50)
                    .forEach(key -> text.append("\n  ").append(key).append("  ttl=").append(commands.ttl(key)));
        } catch (RuntimeException e) {
            text.append("\n  (could not read: ").append(e.getMessage()).append(')');
        }
        return text.toString();
    }
}
