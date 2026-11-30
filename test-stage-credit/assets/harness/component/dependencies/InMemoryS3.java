// test-credit harness v2
package com.example.app.component.dependencies;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import software.amazon.awssdk.awscore.exception.AwsErrorDetails;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.core.sync.ResponseTransformer;
import software.amazon.awssdk.http.AbortableInputStream;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectResponse;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectResponse;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.S3Object;

/**
 * An S3Client that keeps everything in memory. Used through S3Dependency.
 *
 * <p>It handles put, get, head, delete and list, in each of the SDK's ways of calling them (bytes, stream,
 * file). Any other operation throws UnsupportedOperationException, so a gap shows up at once: add the
 * operation here when an app needs it.
 *
 * <p>Enough of S3's behaviour is copied that common app code takes the same branch as against the real
 * thing: a missing key throws NoSuchKeyException with status 404 and error code NoSuchKey, objects carry
 * lastModified, eTag and contentLength, and a listing honours maxKeys (and continues from its token).
 * Delimiters, versions, copy and multipart are not here.
 */
final class InMemoryS3 implements S3Client {

    private final Map<String, Map<String, Stored>> buckets = new ConcurrentHashMap<>();
    private volatile boolean down;

    @Override
    public PutObjectResponse putObject(PutObjectRequest request, RequestBody body) {
        failIfDown();
        try (InputStream in = body.contentStreamProvider().newStream()) {
            Stored stored = new Stored(in.readAllBytes());
            objects(request.bucket()).put(request.key(), stored);
            return PutObjectResponse.builder().eTag(stored.eTag).build();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public <T> T getObject(GetObjectRequest request, ResponseTransformer<GetObjectResponse, T> transformer) {
        failIfDown();
        Stored stored = find(request.bucket(), request.key());
        GetObjectResponse response = GetObjectResponse.builder().contentLength((long) stored.bytes.length)
                .eTag(stored.eTag).lastModified(stored.lastModified).build();
        try {
            return transformer.transform(response, AbortableInputStream.create(new ByteArrayInputStream(stored.bytes)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public HeadObjectResponse headObject(HeadObjectRequest request) {
        failIfDown();
        Stored stored = find(request.bucket(), request.key());
        return HeadObjectResponse.builder().contentLength((long) stored.bytes.length)
                .eTag(stored.eTag).lastModified(stored.lastModified).build();
    }

    @Override
    public DeleteObjectResponse deleteObject(DeleteObjectRequest request) {
        failIfDown();
        objects(request.bucket()).remove(request.key());
        return DeleteObjectResponse.builder().build();
    }

    @Override
    public ListObjectsV2Response listObjectsV2(ListObjectsV2Request request) {
        failIfDown();
        String prefix = request.prefix() == null ? "" : request.prefix();
        String after = request.continuationToken() != null ? request.continuationToken() : request.startAfter();
        int max = request.maxKeys() == null ? 1000 : request.maxKeys();
        List<S3Object> contents = new ArrayList<>();
        boolean truncated = false;
        Map<String, Stored> bucket = objects(request.bucket());
        synchronized (bucket) {   // a synchronized map must be locked by hand while it is walked
            for (Map.Entry<String, Stored> entry : bucket.entrySet()) {
                if (!entry.getKey().startsWith(prefix) || (after != null && entry.getKey().compareTo(after) <= 0)) {
                    continue;
                }
                if (contents.size() == max) {
                    truncated = true;
                    break;
                }
                Stored stored = entry.getValue();
                contents.add(S3Object.builder().key(entry.getKey()).size((long) stored.bytes.length)
                        .eTag(stored.eTag).lastModified(stored.lastModified).build());
            }
        }
        // The continuation token is simply the last key returned.
        return ListObjectsV2Response.builder().contents(contents).keyCount(contents.size()).maxKeys(max).isTruncated(truncated)
                .nextContinuationToken(truncated ? contents.get(contents.size() - 1).key() : null).build();
    }

    @Override
    public String serviceName() {
        return "s3";
    }

    @Override
    public void close() {
        // nothing to release
    }

    // ---- for S3Dependency ----

    List<String> keys(String bucket) {
        Map<String, Stored> objects = objects(bucket);
        synchronized (objects) {
            return List.copyOf(objects.keySet());
        }
    }

    void clear() {
        buckets.clear();
    }

    String describe() {
        StringBuilder text = new StringBuilder("S3 (in memory)" + (down ? ", told to fail every call" : "") + ":");
        buckets.forEach((bucket, objects) -> {
            synchronized (objects) {
                text.append("\n  bucket ").append(bucket).append(": ").append(objects.keySet());
            }
        });
        return text.toString();
    }

    void down(boolean isDown) {
        this.down = isDown;
    }

    private void failIfDown() {
        if (down) {
            throw S3Exception.builder().statusCode(503).message("Service Unavailable (the scenario said S3 is down)").build();
        }
    }

    private Map<String, Stored> objects(String bucket) {
        return buckets.computeIfAbsent(bucket, name -> java.util.Collections.synchronizedMap(new TreeMap<>()));
    }

    private Stored find(String bucket, String key) {
        Stored stored = objects(bucket).get(key);
        if (stored == null) {
            String message = "The specified key does not exist. (" + key + " in bucket " + bucket + ")";
            throw NoSuchKeyException.builder().statusCode(404).message(message)
                    .awsErrorDetails(AwsErrorDetails.builder().errorCode("NoSuchKey").errorMessage(message).serviceName("S3").build())
                    .build();
        }
        return stored;
    }

    /** One object: its bytes, and the metadata a real bucket would report. */
    private static final class Stored {
        final byte[] bytes;
        final Instant lastModified = Instant.now();
        final String eTag;

        Stored(byte[] bytes) {
            this.bytes = bytes;
            this.eTag = "\"" + md5Hex(bytes) + "\"";   // what S3 reports for an ordinary upload
        }

        private static String md5Hex(byte[] bytes) {
            try {
                return String.format("%032x", new java.math.BigInteger(1, java.security.MessageDigest.getInstance("MD5").digest(bytes)));   // keeps leading zeros
            } catch (java.security.NoSuchAlgorithmException e) {
                throw new IllegalStateException(e);
            }
        }
    }
}
