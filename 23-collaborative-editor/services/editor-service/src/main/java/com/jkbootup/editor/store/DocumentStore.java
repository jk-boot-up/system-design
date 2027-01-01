package com.jkbootup.editor.store;

import com.jkbootup.editor.core.Update;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

/** Everything that outlives a server: who may open a document, the log of its updates in one order, and its snapshots. */
public interface DocumentStore {

    record Document(UUID id, String title, String owner, long headSeq, long snapshotSeq, Instant createdAt, Instant updatedAt) { }

    record Created(Document document, boolean fresh) { }

    record Head(long seq, int accessVersion) { }

    record Stored(long seq, Update update) { }

    record Snapshot(long seq, byte[] body) { }

    /** The log while this thread holds the document's lock: nobody else can append until it is done. */
    interface LockedLog {
        long headSeq();

        /** Committed updates that this server has not seen, because another one stored them. */
        List<Stored> after(long seq);

        /** Takes the next sequence number. Nothing is visible to others before the whole block commits. */
        long append(Update update);
    }

    /** The same key from the same owner always gives the same document. */
    Created create(String owner, String title, String text, String idempotencyKey);

    Optional<Document> find(UUID document);

    List<Document> visibleTo(String user);

    boolean delete(UUID document);

    Optional<Role> role(UUID document, String user);

    /** Null takes the access away. Raises the access version, by which open sessions notice. */
    void setRole(UUID document, String user, Role role);

    int newSite(UUID document, String user);

    Optional<String> siteOwner(UUID document, int site);

    /** Newest first. */
    List<Snapshot> snapshots(UUID document);

    List<Stored> updatesAfter(UUID document, long seq, int limit);

    /** Runs the block as one transaction under the document's lock. */
    <T> T append(UUID document, Function<LockedLog, T> block);

    /** Keeps the newest two snapshots and the log since the older of them, in one transaction. */
    void saveSnapshot(UUID document, Snapshot snapshot);

    /** Documents that are missing from the answer do not exist any more. */
    Map<UUID, Head> heads(Collection<UUID> documents);
}
