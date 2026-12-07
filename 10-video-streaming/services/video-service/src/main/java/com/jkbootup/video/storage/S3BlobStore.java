package com.jkbootup.video.storage;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.Delete;
import software.amazon.awssdk.services.s3.model.DeleteObjectsRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.ObjectIdentifier;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

/** S3-compatible object storage (AWS S3, MinIO, SeaweedFS, R2). Uploads are staged to a temp file so the size limit is enforced before anything is stored. */
public class S3BlobStore implements BlobStore {
    private final S3Client s3;
    private final String bucket;

    public S3BlobStore(S3Client s3, String bucket) {
        this.s3 = s3;
        this.bucket = bucket;
        ensureBucket();
    }

    /** Creates the bucket if missing. Several nodes start at once and the storage may still be starting: retry, and treat "already exists" as success. */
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
    public long put(String key, InputStream in, long maxBytes, String contentType) throws IOException {
        Path tmp = Files.createTempFile("upload", ".part");
        try {
            long n;
            try (var out = Files.newOutputStream(tmp)) {
                long total = 0; byte[] buf = new byte[64 * 1024]; int r;
                while ((r = in.read(buf)) > 0) { total += r; if (total > maxBytes) throw new TooLargeException(maxBytes); out.write(buf, 0, r); }
                n = total;
            }
            putFile(key, tmp, contentType);
            return n;
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    @Override
    public void putFile(String key, Path file, String contentType) {
        s3.putObject(PutObjectRequest.builder().bucket(bucket).key(BlobStore.safeKey(key)).contentType(contentType).build(), RequestBody.fromFile(file));
    }

    @Override
    public Optional<Blob> get(String key) {
        try {
            var r = s3.getObject(GetObjectRequest.builder().bucket(bucket).key(BlobStore.safeKey(key)).build());
            return Optional.of(new Blob(r, r.response().contentLength(), r.response().contentType()));
        } catch (NoSuchKeyException e) {
            return Optional.empty();
        }
    }

    @Override
    public void downloadTo(String key, Path target) throws IOException {
        Files.deleteIfExists(target);
        s3.getObject(GetObjectRequest.builder().bucket(bucket).key(BlobStore.safeKey(key)).build(), target);
    }

    @Override
    public void deletePrefix(String prefix) {
        String p = BlobStore.safeKey(prefix) + "/";
        String token = null;
        do {
            var page = s3.listObjectsV2(ListObjectsV2Request.builder().bucket(bucket).prefix(p).continuationToken(token).build());
            if (!page.contents().isEmpty()) {
                s3.deleteObjects(DeleteObjectsRequest.builder().bucket(bucket)
                        .delete(Delete.builder().objects(page.contents().stream().map(o -> ObjectIdentifier.builder().key(o.key()).build()).toList()).build()).build());
            }
            token = page.nextContinuationToken();
        } while (token != null);
    }
}
