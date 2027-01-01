package com.jkbootup.objects.api;

import com.jkbootup.objects.ObjectsProperties;
import com.jkbootup.objects.ObjectsProperties.Account;
import com.jkbootup.objects.core.Lister;
import com.jkbootup.objects.core.SigV4;
import com.jkbootup.objects.service.ApiException;
import com.jkbootup.objects.service.ObjectService;
import com.jkbootup.objects.store.MetadataStore;
import com.jkbootup.objects.store.MetadataStore.Bucket;
import com.jkbootup.objects.store.MetadataStore.Draft;
import com.jkbootup.objects.store.MetadataStore.Upload;
import com.jkbootup.objects.store.MetadataStore.Version;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * Paths, verbs, headers and codes of S3; answers in JSON instead of XML. The first part of the path is the bucket, all the rest is the key, and a word in the
 * query ({@code ?uploads}) chooses the operation. That does not fit method annotations, so this class takes the request apart itself.
 */
@RestController
class S3Controller {
    record BucketView(String name, boolean versioning, Instant createdAt) {}
    record ObjectView(String key, long size, String etag, Instant lastModified, String versionId) {}
    record ListView(String bucket, String prefix, String delimiter, List<ObjectView> objects, List<String> commonPrefixes, String nextAfter) {}
    record VersionView(String versionId, boolean latest, boolean deleteMarker, long size, String etag, Instant createdAt) {}
    record PartView(int partNumber, String etag, long size) {}
    record CompletePart(int partNumber, String etag) {}
    record CompleteRequest(List<CompletePart> parts) {}

    private static final DateTimeFormatter HTTP_DATE = DateTimeFormatter.ofPattern("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.ENGLISH).withZone(ZoneOffset.UTC);

    private final MetadataStore metadata;
    private final ObjectService objects;
    private final ObjectsProperties props;
    private final JsonMapper json;
    private final Clock clock;
    private final MeterRegistry metrics;

    S3Controller(MetadataStore metadata, ObjectService objects, ObjectsProperties props, JsonMapper json, Clock clock, MeterRegistry metrics) {
        this.metadata = metadata;
        this.objects = objects;
        this.props = props;
        this.json = json;
        this.clock = clock;
        this.metrics = metrics;
    }

    private record Call(HttpServletRequest q, HttpServletResponse a, Account caller, Bucket bucket, String key, List<String[]> query) {
        String arg(String name) { return SigV4.find(query, name); }
        boolean has(String name) { return arg(name) != null; }
        UUID uploadId() { try { return UUID.fromString(arg("uploadId")); } catch (IllegalArgumentException e) { throw ApiException.noSuchUpload(); } }
    }

    @RequestMapping("/**")
    void handle(HttpServletRequest q, HttpServletResponse a) throws IOException {
        long began = System.nanoTime();
        String op = "other";
        try {
            Account caller = (Account) q.getAttribute(Security.CALLER);
            List<String[]> query = SigV4.parse(q.getQueryString());
            String path = q.getRequestURI().substring(1), method = q.getMethod();
            if (path.isEmpty()) {
                if (!method.equals("GET")) throw unsupported();
                send(a, 200, Map.of("buckets", metadata.buckets(caller.owner()).stream().map(b -> new BucketView(b.name(), b.versioning(), b.createdAt())).toList()));
                return;
            }
            int slash = path.indexOf('/');
            String name = SigV4.decode(slash < 0 ? path : path.substring(0, slash)), key = slash < 0 ? "" : SigV4.decode(path.substring(slash + 1));
            if (key.isEmpty() && method.equals("PUT")) {
                op = "create_bucket";
                createBucket(a, caller, name, "enabled".equals(SigV4.find(query, "versioning")));
                return;
            }
            Bucket bucket = metadata.bucket(name).orElseThrow(ApiException::noSuchBucket);
            if (!bucket.owner().equals(caller.owner()) && !caller.admin()) throw new ApiException(403, "AccessDenied", "the bucket belongs to somebody else");
            Call c = new Call(q, a, caller, bucket, key, query);
            if (key.isEmpty()) {
                op = method.equals("GET") ? c.has("events") ? "events" : "list" : "delete_bucket";
                switch (method) {
                    case "GET" -> { if (c.has("events")) events(c); else list(c); }
                    case "HEAD" -> a.setStatus(200);
                    case "DELETE" -> { metadata.deleteBucket(bucket.id()); a.setStatus(204); }
                    default -> throw unsupported();
                }
                return;
            }
            checkKey(key);
            op = method.toLowerCase(Locale.ROOT) + (c.has("uploadId") || c.has("uploads") ? "_multipart" : "_object");
            switch (method) {
                case "PUT" -> { if (c.has("uploadId")) putPart(c); else put(c); }
                case "GET" -> { if (c.has("uploadId")) listParts(c); else if (c.has("versions")) versions(c); else get(c, true); }
                case "HEAD" -> get(c, false);
                case "POST" -> { if (c.has("uploads")) startUpload(c); else if (c.has("uploadId")) complete(c); else if (c.has("presign")) presign(c); else throw unsupported(); }
                case "DELETE" -> { if (c.has("uploadId")) abort(c); else { metadata.delete(bucket, key, versionId(c), props.deleteGrace()); a.setStatus(204); } }
                default -> throw unsupported();
            }
        } finally {
            Timer.builder("objects.requests").tag("op", op).register(metrics).record(Duration.ofNanos(System.nanoTime() - began));
        }
    }

    // ---------- buckets ----------

    private void createBucket(HttpServletResponse a, Account caller, String name, boolean versioning) throws IOException {
        if (!name.matches("[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]")) throw new ApiException(400, "InvalidBucketName", "3 to 63 lower-case letters, digits, dots and hyphens");
        Bucket b = metadata.createBucket(name, caller.owner(), versioning);
        send(a, 200, new BucketView(b.name(), b.versioning(), b.createdAt()));
    }

    private void list(Call c) throws IOException {
        String prefix = or(c.arg("prefix"), ""), delimiter = or(c.arg("delimiter"), null), after = or(c.arg("after"), null);
        int limit = number(or(c.arg("limit"), "1000"), 1, 1000);
        var r = Lister.list(prefix, delimiter, after, limit, range -> metadata.page(c.bucket.id(), range), Version::key);
        send(c.a, 200, new ListView(c.bucket.name(), prefix, delimiter, r.items().stream().map(S3Controller::view).toList(), r.commonPrefixes(), r.next()));
    }

    private void events(Call c) throws IOException {
        var e = metadata.events(c.bucket.id(), c.arg("after"), number(or(c.arg("limit"), "100"), 1, 1000));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("events", e);
        out.put("next", e.isEmpty() ? c.arg("after") : e.getLast().cursor());
        send(c.a, 200, out);
    }

    // ---------- objects ----------

    private void put(Call c) throws IOException {
        String none = c.q.getHeader("If-None-Match");
        if (none != null && !none.equals("*")) throw new ApiException(501, "NotImplemented", "If-None-Match on a write supports only *");
        StringBuilder meta = new StringBuilder();
        for (String h : Collections.list(c.q.getHeaderNames())) {
            if (h.toLowerCase(Locale.ROOT).startsWith("x-amz-meta-")) meta.append(h.toLowerCase(Locale.ROOT)).append('=').append(SigV4.encode(c.q.getHeader(h), false)).append('\n');
        }
        if (meta.length() > 2048) throw new ApiException(400, "MetadataTooLarge", "user metadata may have 2 KB");
        Draft d = new Draft(c.key, or(c.q.getContentType(), "application/octet-stream"), meta.toString(), tag(c.q.getHeader("If-Match")), none != null, c.q.getHeader("Idempotency-Key"));
        // A condition that already fails is answered before gigabytes are read; the commit checks it again, and only that check counts.
        if (d.onlyNew() && metadata.latest(c.bucket.id(), c.key).filter(v -> !v.deleteMarker()).isPresent() && d.idempotencyKey() == null) throw new ApiException(412, "PreconditionFailed", "the object exists already");
        Version v = objects.put(c.bucket, d, body(c));
        c.a.setHeader("ETag", '"' + v.etag() + '"');
        c.a.setHeader("x-amz-version-id", Long.toString(v.id()));
        send(c.a, 200, view(v));
    }

    private void get(Call c, boolean withBody) throws IOException {
        Long id = versionId(c);
        Version v = (id == null ? metadata.latest(c.bucket.id(), c.key) : metadata.version(c.bucket.id(), c.key, id)).orElseThrow(ApiException::noSuchKey);
        if (v.deleteMarker()) throw ApiException.noSuchKey();
        String want = tag(c.q.getHeader("If-Match")), known = tag(c.q.getHeader("If-None-Match"));
        if (want != null && !want.equals(v.etag())) throw new ApiException(412, "PreconditionFailed", "the object has another ETag now");
        c.a.setHeader("ETag", '"' + v.etag() + '"');
        c.a.setHeader("Last-Modified", HTTP_DATE.format(v.createdAt()));
        c.a.setHeader("x-amz-version-id", Long.toString(v.id()));
        if (v.etag().equals(known)) { c.a.setStatus(304); return; }
        ByteRange r = ByteRange.parse(c.q.getHeader("Range"), v.size());
        Runnable headers = () -> {
            c.a.setStatus(r.partial() ? 206 : 200);
            c.a.setContentType(v.contentType());
            c.a.setHeader("Accept-Ranges", "bytes");
            c.a.setHeader("X-Content-Type-Options", "nosniff");               // an uploaded text file must not run as a script
            if (r.partial()) c.a.setHeader("Content-Range", "bytes " + r.from() + "-" + (r.to() - 1) + "/" + v.size());
            for (String line : v.userMetadata().split("\n")) if (!line.isEmpty()) c.a.setHeader(line.substring(0, line.indexOf('=')), SigV4.decode(line.substring(line.indexOf('=') + 1)));
            c.a.setContentLengthLong(r.to() - r.from());
        };
        if (withBody) objects.copy(v, r.from(), r.to(), c.a.getOutputStream(), headers);
        else headers.run();
    }

    private void versions(Call c) throws IOException {
        send(c.a, 200, Map.of("versions", metadata.history(c.bucket.id(), c.key).stream()
                .map(v -> new VersionView(Long.toString(v.id()), v.latest(), v.deleteMarker(), v.size(), v.etag(), v.createdAt())).toList()));
    }

    /** Signs with the caller's own key, for scripts without a signing library. The link can do what the caller can do, for a limited time. */
    private void presign(Call c) throws IOException {
        String method = or(c.arg("method"), "GET");
        if (!List.of("GET", "PUT").contains(method)) throw new ApiException(400, "InvalidArgument", "a link can GET or PUT");
        int seconds = number(or(c.arg("expires"), "300"), 1, 604_800);
        String link = SigV4.presign(method, c.q.getHeader("Host"), c.q.getRequestURI(), "", c.caller.accessKey(), c.caller.secret(), clock.instant(), Duration.ofSeconds(seconds));
        send(c.a, 200, Map.of("url", c.q.getScheme() + "://" + c.q.getHeader("Host") + link, "expiresInSeconds", seconds));
    }

    // ---------- multipart ----------

    private void startUpload(Call c) throws IOException { send(c.a, 200, Map.of("uploadId", metadata.createUpload(c.bucket, c.key, or(c.q.getContentType(), "application/octet-stream")), "minPartBytes", props.minPartBytes())); }

    private Upload open(Call c) { return metadata.upload(c.uploadId(), false).filter(u -> u.bucketId() == c.bucket.id() && u.key().equals(c.key)).orElseThrow(ApiException::noSuchUpload); }

    private void putPart(Call c) throws IOException {
        if (!open(c).state().equals("OPEN")) throw ApiException.noSuchUpload();
        String etag = objects.putPart(c.uploadId(), number(c.arg("partNumber"), 1, 10_000), body(c));
        c.a.setHeader("ETag", '"' + etag + '"');
        send(c.a, 200, Map.of("etag", etag));
    }

    private void listParts(Call c) throws IOException {
        open(c);
        send(c.a, 200, Map.of("parts", metadata.uploadParts(c.uploadId()).stream().map(p -> new PartView(p.number(), p.etag(), p.size())).toList()));
    }

    private void complete(Call c) throws IOException {
        open(c);
        byte[] body = c.q.getInputStream().readNBytes(2 << 20);
        String hash = (String) c.q.getAttribute(Security.PAYLOAD);
        if (!hash.equals(SigV4.UNSIGNED) && !hash.equalsIgnoreCase(SigV4.hash(body))) throw new ApiException(400, "XAmzContentSHA256Mismatch", "the body does not match its signed hash");
        CompleteRequest r = json.readValue(body, CompleteRequest.class);
        if (r == null || r.parts == null) throw new ApiException(400, "InvalidArgument", "the body must list the parts");
        Version v = objects.complete(c.bucket, c.uploadId(), r.parts.stream().map(CompletePart::partNumber).toList(), r.parts.stream().map(p -> tag(p.etag)).toList());
        c.a.setHeader("ETag", '"' + v.etag() + '"');
        send(c.a, 200, view(v));
    }

    private void abort(Call c) { open(c); metadata.abort(c.uploadId()); c.a.setStatus(204); }

    // ---------- helpers ----------

    private ObjectService.Upload body(Call c) throws IOException {
        String hash = (String) c.q.getAttribute(Security.PAYLOAD);
        if (hash.startsWith("STREAMING")) throw new ApiException(501, "NotImplemented", "chunk signatures are not supported; send " + SigV4.UNSIGNED);
        return new ObjectService.Upload(c.q.getInputStream(), c.q.getContentLengthLong(), c.q.getHeader("Content-MD5"), hash.equals(SigV4.UNSIGNED) ? null : hash);
    }

    private static void checkKey(String key) {
        if (key.getBytes(StandardCharsets.UTF_8).length > 1024) throw new ApiException(400, "KeyTooLongError", "a key has at most 1024 bytes");
        if (key.indexOf('\0') >= 0) throw new ApiException(400, "InvalidArgument", "a key must not contain the zero character");
        // The server and proxies on the way would "clean" such paths, and the signature would then be for another object.
        for (String part : key.split("/")) if (part.equals(".") || part.equals("..")) throw new ApiException(400, "InvalidArgument", "a key must not contain . or .. as a part");
    }

    private static Long versionId(Call c) {
        String v = c.arg("versionId");
        if (v == null) return null;
        try { return Long.parseLong(v); } catch (NumberFormatException e) { throw new ApiException(404, "NoSuchVersion", "there is no such version"); }
    }

    private static int number(String s, int min, int max) {
        try {
            int n = Integer.parseInt(s);
            if (n >= min && n <= max) return n;
        } catch (NumberFormatException e) { /* the answer is the same */ }
        throw new ApiException(400, "InvalidArgument", "expected a number from " + min + " to " + max);
    }

    private static String tag(String header) { return header == null ? null : header.replace("\"", "").strip(); }
    private static String or(String v, String fallback) { return v == null || v.isEmpty() ? fallback : v; }
    private static ApiException unsupported() { return new ApiException(405, "MethodNotAllowed", "this resource does not support the method"); }
    private static ObjectView view(Version v) { return new ObjectView(v.key(), v.size(), v.etag(), v.createdAt(), Long.toString(v.id())); }

    private void send(HttpServletResponse a, int status, Object body) throws IOException {
        byte[] b = json.writeValueAsBytes(body);
        a.setStatus(status);
        a.setContentType("application/json");
        a.setContentLength(b.length);
        a.getOutputStream().write(b);
    }
}
