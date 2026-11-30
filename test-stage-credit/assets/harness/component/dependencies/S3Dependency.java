// test-credit harness v2
package com.example.app.component.dependencies;

import java.util.List;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import software.amazon.awssdk.services.s3.S3Client;

/** S3, replaced by one that lives in memory. The app is given the same client that client() returns. */
public final class S3Dependency implements Dependency {

    private final InMemoryS3 s3 = new InMemoryS3();

    /** A normal S3Client. Use it the normal way: client().putObject(...), client().getObjectAsBytes(...). */
    public S3Client client() {
        return s3;
    }

    // ---- helpers ----

    /** The keys a bucket holds, in order. */
    public List<String> keys(String bucket) {
        return s3.keys(bucket);
    }

    /** Every operation fails, as if S3 were unavailable. */
    public void isDown() {
        s3.down(true);
    }

    // ---- for the harness ----

    @Override
    public void replaceTheAppsBeans(ConfigurableListableBeanFactory beans) {
        Dependency.replaceBeansOfType(beans, S3Client.class, s3);
    }

    @Override
    public String describe() {
        return s3.describe();
    }

    @Override
    public void reset() {
        s3.clear();
        s3.down(false);
    }
}
