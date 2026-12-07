package com.jkbootup.sync.storage;

import java.io.IOException;
import java.util.Optional;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;

/** S3-compatible object storage (AWS S3, MinIO, SeaweedFS, R2). */
public class S3ChunkStore implements ChunkStore {
    private final S3Client s3;
    private final String bucket;

    public S3ChunkStore(S3Client s3, String bucket) {
        this.s3 = s3;
        this.bucket = bucket;
        ensureBucket();
    }

    /** Several nodes start at once and the storage may still be starting: retry, and treat "already exists" as success. */
    private void ensureBucket() {
        RuntimeException last = null;
        for (int i = 0; i < 30; i++) {
            try {
                try { s3.headBucket(b -> b.bucket(bucket)); return; } catch (software.amazon.awssdk.services.s3.model.NoSuchBucketException e) { /* create below */ }
                s3.createBucket(b -> b.bucket(bucket));
                return;
            } catch (software.amazon.awssdk.services.s3.model.BucketAlreadyOwnedByYouException | software.amazon.awssdk.services.s3.model.BucketAlreadyExistsException e) {
                return;
            } catch (RuntimeException e) {
                last = e;
                try { Thread.sleep(1000); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); throw e; }
            }
        }
        throw last;
    }

    @Override
    public void put(String hash, byte[] bytes) throws IOException {
        s3.putObject(b -> b.bucket(bucket).key(ChunkStore.key(hash)).contentType("application/octet-stream"), RequestBody.fromBytes(bytes));
    }

    @Override
    public Optional<byte[]> get(String hash) {
        try {
            return Optional.of(s3.getObjectAsBytes(b -> b.bucket(bucket).key(ChunkStore.key(hash))).asByteArray());
        } catch (NoSuchKeyException e) {
            return Optional.empty();
        }
    }

    @Override
    public void delete(String hash) { s3.deleteObject(b -> b.bucket(bucket).key(ChunkStore.key(hash))); }
}
