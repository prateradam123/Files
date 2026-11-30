// test-credit harness v2
package com.example.app.component.dependencies;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import de.bwaldvogel.mongo.MongoServer;
import de.bwaldvogel.mongo.backend.memory.MemoryBackend;
import java.util.ArrayList;
import java.util.List;
import org.bson.Document;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.test.context.DynamicPropertyRegistry;

/**
 * The app's MongoDB, replaced by mongo-java-server: a MongoDB server written in Java that runs inside the test's
 * own JVM on a random port. It comes from Maven Central like any library: no mongod download, no Docker.
 *
 * <p>Optional. Copy it into the dependencies package only for an app that uses MongoDB, add a field and a
 * mongo() method to Dependencies, and put it in all(). Test dependency: de.bwaldvogel:mongo-java-server
 * (1.47.0 ran here, Boot 3.4).
 *
 * <p>It is an imitation of MongoDB, not MongoDB: inserts, finds, updates, deletes, indexes (unique ones are
 * enforced) and the common query and update operators behave as in MongoDB, so a scenario shows what the app
 * does with them. It does not cover transactions, change streams, most of the aggregation pipeline or Atlas
 * search. If the app relies on one of those, say in the PR which scenarios cannot be written and why.
 *
 * <p>Replaces no bean: it gives the app a new address in spring.data.mongodb.uri, and in each app-specific
 * property named with {@link #addressAlsoIn}. The production URI's credentials, replicaSet and TLS options are
 * not used. reset() empties every collection but keeps the collections and their indexes, because Spring Data
 * creates indexes once at start-up; then it empties the app's Spring caches, since ids are reused.
 *
 * <p>ADAPT: the database name, which must be the one the app uses (from its URI or spring.data.mongodb.database).
 */
public final class MongoDependency implements Dependency {

    private final String database;
    private final MongoServer server = new MongoServer(new MemoryBackend());
    private final String address;
    private final MongoClient client;
    private final List<String> addressProperties = new ArrayList<>();
    private ConfigurableListableBeanFactory beans;

    public MongoDependency(String database) {
        this.database = database;
        this.address = "mongodb://localhost:" + server.bind().getPort() + "/" + database;
        this.client = MongoClients.create(address);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            client.close();
            server.shutdownNow();
        }, "component-mongo-stop"));
    }

    /** Also put the address in a property the app reads its own Mongo URI from. */
    public MongoDependency addressAlsoIn(String property) {
        addressProperties.add(property);
        return this;
    }

    /** The database, for a Given step that stores a document directly or a Then step that reads one. */
    public MongoDatabase db() {
        return client.getDatabase(database);
    }

    @Override
    public void pointTheAppAtIt(DynamicPropertyRegistry registry) {
        registry.add("spring.data.mongodb.uri", () -> address);
        for (String property : addressProperties) {
            registry.add(property, () -> address);
        }
    }

    @Override
    public void replaceTheAppsBeans(ConfigurableListableBeanFactory beans) {
        this.beans = beans;   // kept only to empty the app's caches in reset()
    }

    @Override
    public void reset() {
        for (String name : db().listCollectionNames()) {
            db().getCollection(name).deleteMany(new Document());
        }
        Dependency.clearSpringCaches(beans);
    }

    @Override
    public String describe() {
        StringBuilder text = new StringBuilder("MongoDB documents, up to 20 per collection:");
        try {
            for (String name : db().listCollectionNames()) {
                text.append("\n  ").append(name).append(':');
                for (Document doc : db().getCollection(name).find().limit(20)) {
                    text.append("\n    ").append(doc.toJson());
                }
            }
        } catch (RuntimeException e) {
            text.append("\n  (could not read: ").append(e.getMessage()).append(')');
        }
        return text.toString();
    }
}
