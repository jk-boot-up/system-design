package com.jkbootup.hotel.payments;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * The provider's own book of charges: one entry per idempotency key, for ever.
 *
 * <p>The three rules a caller relies on when it does not know what happened to a request:
 * a repeated charge returns the stored answer and takes no more money; a void makes sure that a charge which is still on its way is refused
 * when it arrives; and a restart forgets nothing, because every change is appended to a file before it is answered.
 */
public final class Ledger {
    public enum Status { APPROVED, DECLINED, VOIDED, REFUNDED }

    public record Charge(String key, long amountCents, String currency, Status status, String reference, long refundedCents) {}

    /** The same key came with another amount or currency: a bug in the caller, never something to guess about. */
    public static final class KeyReused extends RuntimeException {
        KeyReused(String key) { super("key " + key + " was used for another charge"); }
    }

    private final Map<String, Charge> charges = new HashMap<>();
    private final Path file;

    /** @param file where changes are appended; null keeps everything in memory only */
    public Ledger(Path file) {
        this.file = file;
        if (file != null && Files.exists(file)) replay();
    }

    public synchronized Charge charge(String key, long amountCents, String currency, String token) {
        Charge known = charges.get(key);
        if (known != null) {
            // A voided key was never charged, so it has no amount to compare with.
            if (known.status() != Status.VOIDED && (known.amountCents() != amountCents || !known.currency().equals(currency))) throw new KeyReused(key);
            return known;
        }
        Status status = "pay_declined".equals(token) ? Status.DECLINED : Status.APPROVED;
        return save(new Charge(key, amountCents, currency, status, "ch_" + UUID.nameUUIDFromBytes(key.getBytes()).toString().substring(0, 13), 0));
    }

    public synchronized Optional<Charge> find(String key) { return Optional.ofNullable(charges.get(key)); }

    /** Closes a key that was never charged. A charge that already happened is returned as it is: the caller must then honour or refund it. */
    public synchronized Charge voidKey(String key) {
        Charge known = charges.get(key);
        return known != null ? known : save(new Charge(key, 0, "-", Status.VOIDED, "-", 0));
    }

    /** One refund per charge; repeating it changes nothing. */
    public synchronized Optional<Charge> refund(String key, long cents) {
        Charge c = charges.get(key);
        if (c == null || c.status() == Status.DECLINED || c.status() == Status.VOIDED) return Optional.empty();
        if (c.status() == Status.REFUNDED) return Optional.of(c);
        if (cents <= 0 || cents > c.amountCents()) throw new IllegalArgumentException("a refund is between 1 and the charged amount");
        return Optional.of(save(new Charge(key, c.amountCents(), c.currency(), Status.REFUNDED, c.reference(), cents)));
    }

    /** Money taken and not given back, in cents. */
    public synchronized long balance() {
        return charges.values().stream().filter(c -> c.status() == Status.APPROVED || c.status() == Status.REFUNDED).mapToLong(c -> c.amountCents() - c.refundedCents()).sum();
    }

    private Charge save(Charge c) {
        if (file != null) {
            String line = String.join("\t", c.key(), Long.toString(c.amountCents()), c.currency(), c.status().name(), c.reference(), Long.toString(c.refundedCents())) + "\n";
            try { Files.writeString(file, line, StandardOpenOption.CREATE, StandardOpenOption.APPEND, StandardOpenOption.DSYNC); }
            catch (IOException e) { throw new UncheckedIOException(e); }
        }
        charges.put(c.key(), c);
        return c;
    }

    private void replay() {
        try {
            for (String line : Files.readAllLines(file)) {
                String[] f = line.split("\t");
                if (f.length != 6) continue;      // the last line of a process that died while writing
                charges.put(f[0], new Charge(f[0], Long.parseLong(f[1]), f[2], Status.valueOf(f[3]), f[4], Long.parseLong(f[5])));
            }
        } catch (IOException e) { throw new UncheckedIOException(e); }
    }
}
