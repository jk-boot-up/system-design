package com.jkbootup.adclicks.collector.core;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * What the ad server puts into the link of an ad: which ad was shown, when, and at what price, with a signature. A click without a real
 * impression cannot be made up, and the id of the impression later serves as the id of the click.
 */
public record ImpressionToken(String adId, String impressionId, long issuedAt, long priceMicros) {
    /** advertiser.ad: the owner is part of the id, so no look-up is needed to know who may see the numbers. */
    public static final Pattern AD_ID = Pattern.compile("[a-z0-9][a-z0-9-]{0,30}\\.[a-z0-9][a-z0-9-]{0,40}");
    private static final Pattern IMPRESSION_ID = Pattern.compile("[A-Za-z0-9-]{1,40}");
    private static final int SIGNATURE_BYTES = 16;
    private static final long MAX_PRICE = 1_000_000_000L;       // 1,000 dollars for one click

    public ImpressionToken {
        if (!AD_ID.matcher(adId).matches() || !IMPRESSION_ID.matcher(impressionId).matches() || issuedAt <= 0 || priceMicros < 0 || priceMicros > MAX_PRICE) {
            throw new IllegalArgumentException("not a valid impression");
        }
    }

    public static final class Signer {
        private final List<Keyed> keys;

        public Signer(List<String> secrets) {
            keys = secrets.stream().map(Keyed::new).toList();
        }

        public String sign(ImpressionToken t) {
            byte[] body = String.join("|", t.adId, t.impressionId, Long.toString(t.issuedAt), Long.toString(t.priceMicros)).getBytes(StandardCharsets.US_ASCII);
            return encode(body) + "." + encode(Arrays.copyOf(keys.getFirst().of(body), SIGNATURE_BYTES));
        }

        /** The signature is checked before anything in the body is looked at. */
        public Optional<ImpressionToken> verify(String token) {
            int dot = token == null || token.length() > 300 ? -1 : token.indexOf('.');
            if (dot < 1) return Optional.empty();
            try {
                byte[] body = Base64.getUrlDecoder().decode(token.substring(0, dot)), given = Base64.getUrlDecoder().decode(token.substring(dot + 1));
                // The last character of a base64 text has spare bits, so the same bytes have several spellings. Only the one we wrote is ours.
                if (!token.equals(encode(body) + "." + encode(given))) return Optional.empty();
                boolean genuine = false;
                for (Keyed k : keys) genuine |= MessageDigest.isEqual(given, Arrays.copyOf(k.of(body), SIGNATURE_BYTES));
                if (!genuine) return Optional.empty();
                String[] f = new String(body, StandardCharsets.US_ASCII).split("\\|", -1);
                if (f.length != 4) return Optional.empty();
                return Optional.of(new ImpressionToken(f[0], f[1], Long.parseLong(f[2]), Long.parseLong(f[3])));
            } catch (IllegalArgumentException e) {
                return Optional.empty();
            }
        }

        private static String encode(byte[] b) {
            return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
        }
    }
}
