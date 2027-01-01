package com.jkbootup.editor.store;

import com.jkbootup.editor.core.Codec;
import com.jkbootup.editor.core.CorruptDataException;
import com.jkbootup.editor.core.Replica;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Builds the current document: the newest snapshot that can be read, and the updates since. */
public final class DocumentLoader {
    private static final Logger log = LoggerFactory.getLogger(DocumentLoader.class);
    private static final int PAGE = 1_000;

    public record Loaded(Replica replica, long seq, long snapshotSeq, int damagedSnapshots) { }

    private DocumentLoader() { }

    public static Loaded load(DocumentStore store, UUID document) {
        int damaged = 0;
        for (DocumentStore.Snapshot s : store.snapshots(document)) {
            try {
                Replica replica = Codec.decodeReplica(s.body());
                return new Loaded(replica, replay(store, document, replica, s.seq()), s.seq(), damaged);
            } catch (CorruptDataException | IllegalArgumentException e) {
                damaged++;          // the log since the snapshot before is still there for exactly this case
                log.error("snapshot {} of document {} cannot be read: {}", s.seq(), document, e.getMessage());
            }
        }
        Replica replica = new Replica();
        return new Loaded(replica, replay(store, document, replica, 0), 0, damaged);
    }

    private static long replay(DocumentStore store, UUID document, Replica replica, long from) {
        long seq = from;
        while (true) {
            var page = store.updatesAfter(document, seq, PAGE);
            for (DocumentStore.Stored u : page) {
                if (u.seq() != seq + 1) throw new CorruptDataException("update " + (seq + 1) + " of document " + document + " is missing");
                replica.receive(u.update());
                seq = u.seq();
            }
            if (page.size() < PAGE) break;
        }
        if (replica.waiting() > 0) throw new CorruptDataException("document " + document + " has updates that build on nothing");
        return seq;
    }
}
