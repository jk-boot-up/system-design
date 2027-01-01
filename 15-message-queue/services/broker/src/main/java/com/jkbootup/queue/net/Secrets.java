package com.jkbootup.queue.net;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Two shared secrets: one for clients, one for the brokers among each other. A connection proves that it knows one by signing a random number
 * from the server, so the secret itself is never sent and a recorded proof is useless on the next connection.
 */
public record Secrets(String client, String cluster) {
    public enum Role { CLIENT, CLUSTER }

    private static final SecureRandom RANDOM = new SecureRandom();

    public Secrets {
        if (client == null || client.length() < 16 || cluster == null || cluster.length() < 16)
            throw new IllegalArgumentException("QUEUE_CLIENT_SECRET and QUEUE_CLUSTER_SECRET must be set, 16 characters or more");
        if (client.equals(cluster)) throw new IllegalArgumentException("the two secrets must differ");
    }

    static byte[] nonce() {
        byte[] out = new byte[32];
        RANDOM.nextBytes(out);
        return out;
    }

    static byte[] proof(String secret, Role role, byte[] nonce) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            mac.update((byte) role.ordinal());
            return mac.doFinal(nonce);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    boolean accepts(Role role, byte[] nonce, byte[] proof) {
        return MessageDigest.isEqual(proof(role == Role.CLUSTER ? cluster : client, role, nonce), proof);
    }
}
