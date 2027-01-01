package com.jkbootup.objects.core;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.stream.Collectors;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Signature version 4, as S3 clients and curl make it: the secret never travels, and a signature is good only for this method, path, query, host and
 * time. A signature can also sit in the query string; such a presigned link lets a browser fetch one object for some minutes without any account.
 */
public final class SigV4 {
    public static final String UNSIGNED = "UNSIGNED-PAYLOAD";
    private static final String ALGORITHM = "AWS4-HMAC-SHA256";
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);
    private static final Duration SKEW = Duration.ofMinutes(15);

    /** {@code path} and {@code query} as they were sent, still encoded. {@code header} answers with the value of a header or null. */
    public record Request(String method, String path, String query, Function<String, String> header) {}

    public record Verified(String accessKey, String payloadHash) {}

    public static final class Invalid extends RuntimeException {
        public final String code;
        Invalid(String code, String message) { super(message); this.code = code; }
    }

    private SigV4() {}

    public static Verified verify(Request r, Function<String, String> secretOf, Instant now) {
        String auth = r.header.apply("authorization");
        List<String[]> query = parse(r.query);
        boolean link = auth == null && find(query, "X-Amz-Signature") != null;
        if (auth == null && !link) throw new Invalid("AccessDenied", "the request is not signed");
        String credential, signedHeaders, signature, stamp, payload;
        if (link) {
            credential = need(find(query, "X-Amz-Credential"));
            signedHeaders = need(find(query, "X-Amz-SignedHeaders"));
            signature = find(query, "X-Amz-Signature");
            stamp = need(find(query, "X-Amz-Date"));
            payload = UNSIGNED;
            query = query.stream().filter(p -> !p[0].equals("X-Amz-Signature")).toList();
        } else {
            if (!auth.startsWith(ALGORITHM + " ")) throw new Invalid("InvalidArgument", "only " + ALGORITHM + " is supported");
            String fields = auth.substring(ALGORITHM.length() + 1);
            credential = field(fields, "Credential");
            signedHeaders = field(fields, "SignedHeaders");
            signature = field(fields, "Signature");
            stamp = need(r.header.apply("x-amz-date"));
            payload = r.header.apply("x-amz-content-sha256");
            if (payload == null) payload = UNSIGNED;
        }
        Instant signedAt;
        long seconds;
        try {
            signedAt = Instant.from(STAMP.parse(stamp));
            seconds = link ? Long.parseLong(need(find(query, "X-Amz-Expires"))) : 0;
        } catch (java.time.DateTimeException | NumberFormatException e) {
            throw new Invalid("InvalidArgument", "the date or the lifetime of the signature cannot be read");
        }
        if (link) {
            if (seconds < 1 || seconds > 604_800) throw new Invalid("InvalidArgument", "a link lives between one second and seven days");
            if (now.isAfter(signedAt.plusSeconds(seconds))) throw new Invalid("AccessDenied", "the link has expired");
            if (signedAt.isAfter(now.plus(SKEW))) throw new Invalid("AccessDenied", "the link is not valid yet");
        } else if (Duration.between(signedAt, now).abs().compareTo(SKEW) > 0) {
            throw new Invalid("RequestTimeTooSkewed", "the clock of the client is more than 15 minutes off");     // an old signature cannot be replayed later
        }
        String[] scope = credential.split("/");
        if (scope.length != 5 || !scope[3].equals("s3") || !stamp.startsWith(scope[1])) throw new Invalid("InvalidArgument", "the credential scope is wrong");
        List<String> names = List.of(signedHeaders.split(";"));
        if (!names.contains("host")) throw new Invalid("InvalidArgument", "the host header must be signed");
        String secret = secretOf.apply(scope[0]);
        // For an unknown key the work is done all the same, so the answer time does not tell which keys exist.
        String expected = signature(r.method, r.path, query, names, r.header, payload, stamp, scope[1], scope[2], secret == null ? "unknown" : secret);
        boolean same = MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII), signature.getBytes(StandardCharsets.US_ASCII));
        if (!same || secret == null) throw new Invalid("SignatureDoesNotMatch", "the key or the signature is wrong");
        return new Verified(scope[0], payload);
    }

    /** A link to one object that works for {@code life}, for anybody who has it. */
    public static String presign(String method, String host, String path, String query, String accessKey, String secret, Instant now, Duration life) {
        String stamp = STAMP.format(now), day = stamp.substring(0, 8);
        String q = (query.isEmpty() ? "" : query + "&") + "X-Amz-Algorithm=" + ALGORITHM + "&X-Amz-Credential=" + encode(accessKey + "/" + day + "/us-east-1/s3/aws4_request", false)
                + "&X-Amz-Date=" + stamp + "&X-Amz-Expires=" + life.toSeconds() + "&X-Amz-SignedHeaders=host";
        String s = signature(method, path, parse(q), List.of("host"), h -> host, UNSIGNED, stamp, day, "us-east-1", secret);
        return path + "?" + q + "&X-Amz-Signature=" + s;
    }

    /** The value of the Authorization header; the caller also sends x-amz-date and x-amz-content-sha256 with the values given here. */
    public static String authorization(String method, String host, String path, String query, String payloadHash, String stamp, String accessKey, String secret) {
        List<String> names = List.of("host", "x-amz-content-sha256", "x-amz-date");
        String day = stamp.substring(0, 8);
        String s = signature(method, path, parse(query), names, h -> switch (h) { case "host" -> host; case "x-amz-date" -> stamp; default -> payloadHash; },
                payloadHash, stamp, day, "us-east-1", secret);
        return ALGORITHM + " Credential=" + accessKey + "/" + day + "/us-east-1/s3/aws4_request, SignedHeaders=" + String.join(";", names) + ", Signature=" + s;
    }

    public static String stamp(Instant now) { return STAMP.format(now); }

    private static String signature(String method, String path, List<String[]> query, List<String> names, Function<String, String> header, String payload,
                                    String stamp, String day, String region, String secret) {
        String canonicalQuery = query.stream().map(p -> encode(p[0], false) + "=" + encode(p[1], false)).sorted().collect(Collectors.joining("&"));
        StringBuilder c = new StringBuilder(method).append('\n').append(encode(decode(path), true)).append('\n').append(canonicalQuery).append('\n');
        for (String n : names) {
            String v = header.apply(n);
            c.append(n.toLowerCase(Locale.ROOT)).append(':').append(v == null ? "" : v.strip().replaceAll(" +", " ")).append('\n');
        }
        c.append('\n').append(String.join(";", names)).append('\n').append(payload);
        String scope = day + "/" + region + "/s3/aws4_request";
        String toSign = ALGORITHM + "\n" + stamp + "\n" + scope + "\n" + HexFormat.of().formatHex(sha256(c.toString().getBytes(StandardCharsets.UTF_8)));
        byte[] key = hmac(hmac(hmac(hmac(("AWS4" + secret).getBytes(StandardCharsets.UTF_8), day), region), "s3"), "aws4_request");
        return HexFormat.of().formatHex(hmac(key, toSign));
    }

    /** Name and value pairs, decoded. A name without "=" has an empty value. */
    public static List<String[]> parse(String query) {
        List<String[]> out = new ArrayList<>();
        if (query == null || query.isEmpty()) return out;
        for (String p : query.split("&")) {
            if (p.isEmpty()) continue;
            int eq = p.indexOf('=');
            out.add(eq < 0 ? new String[] {decode(p), ""} : new String[] {decode(p.substring(0, eq)), decode(p.substring(eq + 1))});
        }
        return out;
    }

    public static String find(List<String[]> query, String name) {
        for (String[] p : query) if (p[0].equals(name)) return p[1];
        return null;
    }

    /** Percent-decoding only. Unlike a web form, a plus sign in a path or here in a query means a plus sign. */
    public static String decode(String s) {
        if (s.indexOf('%') < 0) return s;
        byte[] in = s.getBytes(StandardCharsets.UTF_8), out = new byte[in.length];
        int n = 0;
        for (int i = 0; i < in.length; i++) {
            if (in[i] != '%') { out[n++] = in[i]; continue; }
            int hi = i + 2 < in.length ? Character.digit(in[i + 1], 16) : -1, lo = i + 2 < in.length ? Character.digit(in[i + 2], 16) : -1;
            if (hi < 0 || lo < 0) throw new Invalid("InvalidURI", "broken percent-encoding");
            out[n++] = (byte) (hi << 4 | lo);
            i += 2;
        }
        return new String(Arrays.copyOf(out, n), StandardCharsets.UTF_8);
    }

    public static String encode(String s, boolean keepSlash) {
        StringBuilder b = new StringBuilder();
        for (byte x : s.getBytes(StandardCharsets.UTF_8)) {
            char c = (char) (x & 0xff);
            if (c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9' || c == '-' || c == '_' || c == '.' || c == '~' || c == '/' && keepSlash) b.append(c);
            else b.append('%').append(HexFormat.of().withUpperCase().toHexDigits(x));
        }
        return b.toString();
    }

    private static String field(String fields, String name) {
        for (String f : fields.split(",")) if (f.strip().startsWith(name + "=")) return f.strip().substring(name.length() + 1);
        throw new Invalid("InvalidArgument", "the Authorization header has no " + name);
    }

    private static String need(String v) {
        if (v == null) throw new Invalid("InvalidArgument", "a part of the signature is missing");
        return v;
    }

    public static String hash(byte[] body) { return HexFormat.of().formatHex(sha256(body)); }

    private static byte[] sha256(byte[] b) {
        try { return MessageDigest.getInstance("SHA-256").digest(b); } catch (GeneralSecurityException e) { throw new IllegalStateException(e); }
    }

    private static byte[] hmac(byte[] key, String text) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(text.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) { throw new IllegalStateException(e); }
    }
}
