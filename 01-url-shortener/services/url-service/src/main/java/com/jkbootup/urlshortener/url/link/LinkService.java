package com.jkbootup.urlshortener.url.link;

import com.jkbootup.urlshortener.url.key.BlockAllocator;
import com.jkbootup.urlshortener.url.key.KeyScrambler;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.regex.Pattern;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

@Service
public class LinkService {
    static final Duration MAX_LIFETIME = Duration.ofDays(3650);
    private static final Pattern IDEMPOTENCY_KEY = Pattern.compile("[A-Za-z0-9_-]{16,64}");
    private static final SecureRandom RANDOM = new SecureRandom();

    private final LinkRepository repository;
    private final UrlNormalizer normalizer;
    private final BlockAllocator allocator;
    private final KeyScrambler scrambler;
    private final Clock clock;
    private final CacheInvalidator cache;

    LinkService(LinkRepository repository, UrlNormalizer normalizer, BlockAllocator allocator, KeyScrambler scrambler, Clock clock,
                CacheInvalidator cache) {
        this.repository = repository;
        this.normalizer = normalizer;
        this.allocator = allocator;
        this.scrambler = scrambler;
        this.clock = clock;
        this.cache = cache;
    }

    public CreateResult create(CreateCommand cmd) {
        String target = normalizer.normalize(cmd.target());
        if (cmd.alias() != null) AliasPolicy.validate(cmd.alias());
        int code = cmd.redirectCode() == null ? 302 : cmd.redirectCode();
        if (code != 301 && code != 302) throw new ApiException(400, "INVALID_REDIRECT_CODE", "redirectCode must be 301 or 302");
        Instant now = clock.instant();
        if (cmd.expiresAt() != null && (!cmd.expiresAt().isAfter(now) || cmd.expiresAt().isAfter(now.plus(MAX_LIFETIME)))) {
            throw new ApiException(400, "INVALID_EXPIRY", "expiresAt must be in the future and at most 10 years ahead");
        }
        String idem = cmd.idempotencyKey();
        if (idem != null) {
            if (!IDEMPOTENCY_KEY.matcher(idem).matches()) {
                throw new ApiException(400, "INVALID_IDEMPOTENCY_KEY", "Idempotency-Key must be 16-64 characters of A-Z a-z 0-9 _ -");
            }
            var existing = repository.findByIdempotencyKey(idem);
            if (existing.isPresent()) return replay(existing.get(), target);
        }

        String token = newToken();
        String key = cmd.alias() != null ? cmd.alias() : scrambler.keyFor(allocator.nextId());
        StoredLink link = new StoredLink(key, target, code, sha256(token), idem, now, cmd.expiresAt(), null);
        try {
            repository.insert(link);
        } catch (DuplicateKeyException e) {
            if (idem != null) {                       // lost a race with the same Idempotency-Key
                var existing = repository.findByIdempotencyKey(idem);
                if (existing.isPresent()) return replay(existing.get(), target);
            }
            if (cmd.alias() != null) throw new ApiException(409, "ALIAS_TAKEN", "alias is already in use");
            throw e;
        }
        cache.linkCreated(key);
        return new CreateResult(link, token, false);
    }

    public StoredLink get(String key) {
        StoredLink link = find(key);
        if (link.isGone(clock.instant())) throw new ApiException(410, "LINK_GONE", "the link was deleted or has expired");
        return link;
    }

    /** Idempotent: deleting an already deleted link succeeds again. */
    public void delete(String key, String deleteToken) {
        StoredLink link = find(key);
        if (deleteToken == null) throw new ApiException(401, "TOKEN_REQUIRED", "a delete token is required");
        if (!MessageDigest.isEqual(sha256(deleteToken).getBytes(StandardCharsets.US_ASCII), link.deleteTokenHash().getBytes(StandardCharsets.US_ASCII))) {
            throw new ApiException(403, "TOKEN_INVALID", "the delete token does not match this link");
        }
        repository.markDeleted(key, clock.instant());
        cache.linkDeleted(key);
    }

    private StoredLink find(String key) {
        if (!AliasPolicy.KEY.matcher(key).matches()) throw notFound();
        return repository.findByKey(key).orElseThrow(LinkService::notFound);
    }

    private static ApiException notFound() {
        return new ApiException(404, "LINK_NOT_FOUND", "no such link");
    }

    private static CreateResult replay(StoredLink existing, String target) {
        if (!existing.target().equals(target)) {
            throw new ApiException(422, "IDEMPOTENCY_KEY_REUSED", "this Idempotency-Key was used with a different request");
        }
        return new CreateResult(existing, null, true);
    }

    private static String newToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
