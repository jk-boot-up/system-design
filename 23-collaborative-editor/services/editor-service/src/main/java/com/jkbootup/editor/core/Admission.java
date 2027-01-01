package com.jkbootup.editor.core;

import java.util.HashMap;
import java.util.Map;

/**
 * Decides, for a batch of updates that is about to be stored, what is new, what has been stored before and what must not be stored at all. It reads
 * the replica and changes nothing, so a transaction that fails leaves no trace.
 */
public final class Admission {

    public sealed interface Decision {
        /** Store this; it may be shorter than what was sent. */
        record Accept(Update update) implements Decision { }

        /** Everything in it is stored already; the sender only missed the acknowledgement. */
        record Duplicate(int next) implements Decision { }

        record Reject(String code, String detail) implements Decision { }
    }

    public record Limits(int maxOps, int maxInsertChars, int maxDocumentChars, int maxBlocks) {
        public static final Limits DEFAULT = new Limits(2_000, 50_000, 1_000_000, 400_000);
    }

    private final Replica replica;
    private final Limits limits;
    private final Dependencies dependencies;
    private final Map<Integer, Integer> next = new HashMap<>();
    private int added;

    public Admission(Replica replica, Limits limits) {
        this.replica = replica;
        this.limits = limits;
        this.dependencies = Dependencies.of(replica);
    }

    public Decision consider(Update sent) {
        int expected = next.getOrDefault(sent.site(), replica.next(sent.site()));
        if (sent.next() <= expected) return new Decision.Duplicate(expected);
        if (sent.from() > expected) {
            return new Decision.Reject("counter-gap", "expected counter " + expected + " of site " + sent.site() + ", got " + sent.from());
        }
        Update update = sent.startingAt(expected);
        if (update.ops().size() > limits.maxOps()) return new Decision.Reject("update-too-large", "at most " + limits.maxOps() + " operations");
        int chars = 0;
        for (Op op : update.ops()) {
            if (op instanceof Op.Insert in) {
                chars += in.text().length();
                if (!wellFormed(in.text())) return new Decision.Reject("malformed-text", "half of a character pair at counter " + in.counter());
            }
        }
        if (chars > limits.maxInsertChars()) return new Decision.Reject("update-too-large", "at most " + limits.maxInsertChars() + " characters");
        if (chars > 0 && replica.doc().length() + added + chars > limits.maxDocumentChars()) {
            return new Decision.Reject("document-too-large", "a document holds at most " + limits.maxDocumentChars() + " characters");
        }
        if (chars > 0 && replica.doc().blockCount() > limits.maxBlocks()) {
            return new Decision.Reject("document-too-large", "the document is in more than " + limits.maxBlocks() + " pieces; copy it to a new one");
        }
        if (!dependencies.holdsFor(update)) return new Decision.Reject("unknown-character", "the update names a character that does not exist here");
        added += chars;
        next.put(update.site(), update.next());
        return new Decision.Accept(update);
    }

    /** Characters outside the basic plane are two units of a Java or JavaScript string; half of one is no text. */
    private static boolean wellFormed(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isHighSurrogate(c)) {
                if (i + 1 == text.length() || !Character.isLowSurrogate(text.charAt(++i))) return false;
            } else if (Character.isLowSurrogate(c)) {
                return false;
            }
        }
        return true;
    }
}
