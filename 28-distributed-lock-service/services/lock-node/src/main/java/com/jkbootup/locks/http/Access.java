package com.jkbootup.locks.http;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;

/**
 * Who may use which locks. Written as {@code name:token:prefix}, separated by commas; a client may touch only locks whose name starts with its
 * prefix, and {@code *} means all. Only a hash of each token is kept in memory.
 */
public final class Access {
    public record Client(String name, String prefix) {
        public boolean mayUse(String lock) {
            return prefix.equals("*") || lock.startsWith(prefix);
        }
    }

    private final Map<String, Client> clients = new HashMap<>();

    public Access(String setting) {
        for (String part : setting.split(",")) {
            String[] f = part.trim().split(":", 3);
            if (f.length != 3 || f[0].isBlank() || f[1].length() < 16 || f[2].isBlank()) {
                throw new IllegalArgumentException("LOCKS_CLIENT_TOKENS needs name:token:prefix with a token of at least 16 characters");
            }
            clients.put(hash(f[1]), new Client(f[0], f[2]));
        }
    }

    /** The client behind an Authorization header, or null. */
    public Client client(String header) {
        if (header == null || !header.startsWith("Bearer ")) return null;
        return clients.get(hash(header.substring(7).trim()));
    }

    private static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
