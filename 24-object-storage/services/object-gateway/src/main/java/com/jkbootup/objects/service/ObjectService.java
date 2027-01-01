package com.jkbootup.objects.service;

import com.jkbootup.objects.ObjectsProperties;
import com.jkbootup.objects.core.MemoryBudget;
import com.jkbootup.objects.core.Stripe;
import com.jkbootup.objects.store.MetadataStore;
import com.jkbootup.objects.store.MetadataStore.Bucket;
import com.jkbootup.objects.store.MetadataStore.Draft;
import com.jkbootup.objects.store.MetadataStore.Part;
import com.jkbootup.objects.store.MetadataStore.Stored;
import com.jkbootup.objects.store.MetadataStore.UploadPart;
import com.jkbootup.objects.store.MetadataStore.Version;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Data before metadata. An object is written in three steps: note the blob, store its shards, commit the name. Dying after any of them leaves either the old
 * object or the new one, never a name that points to missing bytes; what is left over is found by its note and cleaned up.
 */
@Service
public class ObjectService {
    /** {@code md5} (base64) and {@code sha256} (hex) are what the client says it sent; null when it did not say. */
    public record Upload(InputStream body, long length, String md5, String sha256) {}

    private final MetadataStore metadata;
    private final BlobWriter writer;
    private final StripeReader reader;
    private final MemoryBudget budget;
    private final ObjectsProperties props;

    ObjectService(MetadataStore metadata, BlobWriter writer, StripeReader reader, MemoryBudget budget, ObjectsProperties props) {
        this.metadata = metadata;
        this.writer = writer;
        this.reader = reader;
        this.budget = budget;
        this.props = props;
    }

    public Version put(Bucket bucket, Draft draft, Upload upload) throws IOException {
        return storeThen(upload, stored -> metadata.commit(bucket, draft, stored, props.deleteGrace()));
    }

    public String putPart(UUID uploadId, int number, Upload upload) throws IOException {
        if (number < 1 || number > 10_000) throw new ApiException(400, "InvalidArgument", "a part number is between 1 and 10000");
        return storeThen(upload, stored -> { metadata.savePart(uploadId, number, stored); return stored.etag(); });
    }

    private interface Commit<T> { T with(Stored stored); }

    private <T> T storeThen(Upload upload, Commit<T> commit) throws IOException {
        if (upload.length > props.maxObjectBytes()) throw new ApiException(413, "EntityTooLarge", "send objects above " + props.maxObjectBytes() + " bytes in parts");
        UUID blob = UUID.randomUUID();
        metadata.beginBlob(blob);
        try {
            MessageDigest md5 = digest("MD5"), sha = upload.sha256 == null ? null : digest("SHA-256");
            InputStream in = new DigestInputStream(upload.body, md5);
            if (sha != null) in = new DigestInputStream(in, sha);
            List<Stripe> stripes = writer.write(blob, in, upload.length);
            long size = stripes.stream().mapToLong(Stripe::dataLength).sum();
            if (upload.length >= 0 && size != upload.length) throw new ApiException(400, "IncompleteBody", "the body ended after " + size + " of " + upload.length + " bytes");
            if (size > props.maxObjectBytes()) throw new ApiException(413, "EntityTooLarge", "send objects above " + props.maxObjectBytes() + " bytes in parts");
            byte[] sum = md5.digest();
            if (upload.md5 != null && !upload.md5.equals(Base64.getEncoder().encodeToString(sum))) throw new ApiException(400, "BadDigest", "the body does not match Content-MD5");
            if (sha != null && !upload.sha256.equalsIgnoreCase(HexFormat.of().formatHex(sha.digest()))) throw new ApiException(400, "XAmzContentSHA256Mismatch", "the body does not match its signed hash");
            return commit.with(new Stored(blob, size, HexFormat.of().formatHex(sum), stripes));
        } catch (IOException | RuntimeException e) {
            try { metadata.abandonBlob(blob); } catch (RuntimeException later) { e.addSuppressed(later); }       // otherwise the pending-blob sweep finds it
            throw e;
        }
    }

    public Version complete(Bucket bucket, UUID upload, List<Integer> numbers, List<String> etags) {
        for (int i = 1; i < numbers.size(); i++) if (numbers.get(i) <= numbers.get(i - 1)) throw new ApiException(400, "InvalidPartOrder", "list the parts by rising number");
        if (numbers.isEmpty()) throw new ApiException(400, "InvalidArgument", "list at least one part");
        return metadata.complete(bucket, upload, numbers, chosen -> {
            MessageDigest all = digest("MD5");
            for (int i = 0; i < chosen.size(); i++) {
                UploadPart p = chosen.get(i);
                if (!p.etag().equals(etags.get(i))) throw new ApiException(400, "InvalidPart", "part " + p.number() + " has another ETag");
                if (i < chosen.size() - 1 && p.size() < props.minPartBytes()) throw new ApiException(400, "EntityTooSmall", "every part but the last needs " + props.minPartBytes() + " bytes");
                all.update(HexFormat.of().parseHex(p.etag()));
            }
            return HexFormat.of().formatHex(all.digest()) + "-" + chosen.size();         // the form that S3 clients know: a hash of hashes
        }, props.deleteGrace());
    }

    /**
     * Writes bytes {@code from} to {@code to} (excluded) of a version. {@code beforeFirstByte} runs once the first piece has been read, so a failure up to
     * there can still become a proper error answer.
     */
    public void copy(Version v, long from, long to, OutputStream out, Runnable beforeFirstByte) throws IOException {
        boolean begun = false;
        if (from < to) {
            for (Part p : metadata.parts(v.id())) {
                long a = Math.max(from, p.start()) - p.start(), b = Math.min(to, p.start() + p.size()) - p.start();
                if (a >= b) continue;
                // All stripes of a blob but the last carry the same number of bytes, so the first one needed is a division and not a search.
                int unit = props.stripeBytes(), first = (int) (a / unit), last = (int) ((b - 1) / unit);
                for (int seq = first; seq <= last; seq += 64) {
                    List<Stripe> stripes = metadata.stripes(p.blob(), seq, Math.min(last, seq + 63));
                    if (stripes.size() != Math.min(last, seq + 63) - seq + 1) throw new IOException("the object was deleted while it was read");
                    for (Stripe s : stripes) {
                        long base = (long) s.seq() * unit;
                        int x = (int) Math.max(0, a - base), y = (int) Math.min(s.dataLength(), b - base);
                        try (var lease = budget.acquire(2L * Math.max(y - x, s.shardLength()))) {
                            byte[] data = reader.read(s, x, y);
                            lease.shrinkTo(data.length);               // a client with a slow line holds these bytes for a long time, so they stay counted
                            if (!begun) { beforeFirstByte.run(); begun = true; }
                            out.write(data);
                        }
                    }
                }
            }
        }
        if (!begun) beforeFirstByte.run();
    }

    private static MessageDigest digest(String name) {
        try { return MessageDigest.getInstance(name); } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
