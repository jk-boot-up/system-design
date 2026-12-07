package com.jkbootup.pastebin;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

@Service
public class PasteService {
    public record Created(String id, Paste paste, String deleteToken) {}

    public static class ApiException extends RuntimeException {
        private final int status;
        private final String code;

        public ApiException(int status, String code, String message) {
            super(message);
            this.status = status;
            this.code = code;
        }

        public int status() { return status; }
        public String code() { return code; }
    }

    static final String ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";
    /** 12 Base62 characters = 62^12 (about 3.2e21) ids: unguessable, and a collision among a billion live pastes is about 1 in 6,000. */
    static final int ID_LENGTH = 12;
    static final Pattern ID = Pattern.compile("[0-9A-Za-z]{" + ID_LENGTH + "}");
    static final Pattern LANGUAGE = Pattern.compile("[a-z0-9+#.-]{1,32}");
    private static final Set<String> NO_LANGUAGE = Set.of();
    private static final SecureRandom RANDOM = new SecureRandom();

    private final KvClient kv;
    private final PasteProperties props;
    private final ObjectMapper json;
    private final Clock clock;

    PasteService(KvClient kv, PasteProperties props, ObjectMapper json, Clock clock) {
        this.kv = kv;
        this.props = props;
        this.json = json;
        this.clock = clock;
    }

    public Created create(String content, String language, Long expiresInSeconds) {
        if (content == null || content.isEmpty()) throw new ApiException(400, "EMPTY_CONTENT", "content is required");
        int size = content.getBytes(StandardCharsets.UTF_8).length;
        if (size > props.maxBytes()) throw new ApiException(413, "CONTENT_TOO_LARGE", "a paste is limited to " + props.maxBytes() + " bytes");
        if (language != null && !LANGUAGE.matcher(language).matches()) throw new ApiException(400, "INVALID_LANGUAGE", "language must be 1-32 characters of a-z 0-9 + # . -");
        Duration ttl = expiresInSeconds == null ? props.defaultTtl() : Duration.ofSeconds(expiresInSeconds);
        if (ttl.compareTo(Duration.ofSeconds(60)) < 0 || ttl.compareTo(props.maxTtl()) > 0) {
            throw new ApiException(400, "INVALID_EXPIRY", "expiresInSeconds must be between 60 and " + props.maxTtl().toSeconds());
        }
        Instant now = clock.instant();
        String id = newId();
        String token = newToken();
        Paste paste = new Paste(content, language, now, now.plus(ttl), sha256(token), size);
        try {
            kv.put(key(id), json.writeValueAsString(paste), ttl.toSeconds(), null);
        } catch (KvClient.Unavailable e) {
            throw new ApiException(503, "STORE_UNAVAILABLE", "the paste store is unavailable, try again");
        }
        return new Created(id, paste, token);
    }

    public Paste get(String id) {
        return load(id).paste();
    }

    public void delete(String id, String token) {
        if (token == null) throw new ApiException(401, "TOKEN_REQUIRED", "a delete token is required");
        Loaded loaded = load(id);
        if (!MessageDigest.isEqual(sha256(token).getBytes(StandardCharsets.US_ASCII), loaded.paste().deleteTokenHash().getBytes(StandardCharsets.US_ASCII))) {
            throw new ApiException(403, "TOKEN_INVALID", "the delete token does not match this paste");
        }
        try {
            kv.delete(key(id), loaded.context());
        } catch (KvClient.Unavailable e) {
            throw new ApiException(503, "STORE_UNAVAILABLE", "the paste store is unavailable, try again");
        }
    }

    private record Loaded(Paste paste, String context) {}

    private Loaded load(String id) {
        if (!ID.matcher(id).matches()) throw notFound();
        try {
            var entry = kv.get(key(id)).orElseThrow(PasteService::notFound);
            // A paste is written once, so concurrent versions should not occur; if they do (e.g. a replayed request), the newest wins.
            Paste paste = entry.versions().stream().map(this::parse).max(Comparator.comparing(Paste::createdAt)).orElseThrow(PasteService::notFound);
            if (!paste.expiresAt().isAfter(clock.instant())) throw notFound();
            return new Loaded(paste, entry.context());
        } catch (KvClient.Unavailable e) {
            throw new ApiException(503, "STORE_UNAVAILABLE", "the paste store is unavailable, try again");
        }
    }

    private Paste parse(String value) {
        return json.readValue(value, Paste.class);
    }

    private static ApiException notFound() {
        return new ApiException(404, "PASTE_NOT_FOUND", "no such paste (it may have expired or been deleted)");
    }

    private static String key(String id) {
        return "paste:" + id;
    }

    static String newId() {
        char[] c = new char[ID_LENGTH];
        for (int i = 0; i < c.length; i++) c[i] = ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length()));
        return new String(c);
    }

    private static String newToken() {
        byte[] b = new byte[32];
        RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
