package com.jkbootup.editor.session;

import com.jkbootup.editor.core.Codec;
import com.jkbootup.editor.core.Id;
import com.jkbootup.editor.core.Op;
import com.jkbootup.editor.core.Side;
import com.jkbootup.editor.core.Update;
import com.jkbootup.editor.store.DocumentStore;
import com.jkbootup.editor.store.Role;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

/** The store in memory, with switches for the failures that a database can have at the worst moment. */
final class MemoryStore implements DocumentStore {
    private static final class Doc {
        final Map<String, Role> roles = new HashMap<>();
        final Map<Integer, String> sites = new HashMap<>();
        final List<Stored> log = new ArrayList<>();
        final List<Snapshot> snapshots = new ArrayList<>();
        long head;
        int access;
    }

    private final Map<UUID, Doc> docs = new HashMap<>();
    boolean failBeforeCommit;
    boolean failAfterCommit;
    boolean failSnapshots;

    synchronized UUID document(String owner, String text) {
        return create(owner, "test", text, UUID.randomUUID().toString()).document().id();
    }

    synchronized int logLength(UUID id) {
        return docs.get(id).log.size();
    }

    synchronized void damageNewestSnapshot(UUID id) {
        byte[] body = snapshots(id).getFirst().body();
        body[body.length / 2] ^= 1;
    }

    @Override
    public synchronized Created create(String owner, String title, String text, String key) {
        UUID id = UUID.randomUUID();
        Doc d = new Doc();
        docs.put(id, d);
        d.roles.put(owner, Role.OWNER);
        if (text != null) {
            int site = newSite(id, owner);
            append(id, log -> log.append(Update.of(site, new Op.Insert(0, Id.ROOT, Side.RIGHT, text))));
        }
        return new Created(find(id).orElseThrow(), true);
    }

    @Override
    public synchronized Optional<Document> find(UUID id) {
        return Optional.ofNullable(docs.get(id)).map(d -> new Document(id, "test", "", d.head, 0, Instant.EPOCH, Instant.EPOCH));
    }

    @Override
    public List<Document> visibleTo(String user) {
        throw new UnsupportedOperationException();
    }

    @Override
    public synchronized boolean delete(UUID id) {
        return docs.remove(id) != null;
    }

    @Override
    public synchronized Optional<Role> role(UUID id, String user) {
        return Optional.ofNullable(docs.get(id)).map(d -> d.roles.get(user));
    }

    @Override
    public synchronized void setRole(UUID id, String user, Role role) {
        docs.get(id).access++;
        if (role == null) docs.get(id).roles.remove(user);
        else docs.get(id).roles.put(user, role);
    }

    @Override
    public synchronized int newSite(UUID id, String user) {
        Doc d = docs.get(id);
        d.sites.put(d.sites.size() + 1, user);
        return d.sites.size();
    }

    @Override
    public synchronized Optional<String> siteOwner(UUID id, int site) {
        return Optional.ofNullable(docs.get(id).sites.get(site));
    }

    @Override
    public synchronized List<Snapshot> snapshots(UUID id) {
        return docs.get(id).snapshots.stream().sorted(Comparator.comparing(Snapshot::seq).reversed()).toList();
    }

    @Override
    public synchronized List<Stored> updatesAfter(UUID id, long seq, int limit) {
        return docs.get(id).log.stream().filter(u -> u.seq() > seq).limit(limit).toList();
    }

    @Override
    public synchronized <T> T append(UUID id, Function<LockedLog, T> block) {
        Doc d = docs.get(id);
        if (d == null) throw new NoSuchElementException();
        List<Stored> added = new ArrayList<>();
        T result = block.apply(new LockedLog() {
            @Override
            public long headSeq() {
                return d.head;
            }

            @Override
            public List<Stored> after(long seq) {
                return updatesAfter(id, seq, Integer.MAX_VALUE);
            }

            @Override
            public long append(Update u) {
                added.add(new Stored(d.head + added.size() + 1, Codec.decodeUpdate(Codec.encode(u))));
                return added.getLast().seq();
            }
        });
        if (failBeforeCommit) throw new IllegalStateException("the database went away before the commit");
        d.log.addAll(added);
        d.head += added.size();
        if (failAfterCommit) throw new IllegalStateException("the database went away after the commit, before it could say so");
        return result;
    }

    @Override
    public synchronized void saveSnapshot(UUID id, Snapshot s) {
        if (failSnapshots) throw new IllegalStateException("no space");
        Doc d = docs.get(id);
        d.snapshots.add(s);
        if (d.snapshots.size() < 2) return;
        long oldest = snapshots(id).get(1).seq();
        d.snapshots.removeIf(x -> x.seq() < oldest);
        d.log.removeIf(u -> u.seq() <= oldest);
    }

    @Override
    public synchronized Map<UUID, Head> heads(Collection<UUID> ids) {
        Map<UUID, Head> heads = new HashMap<>();
        for (UUID id : ids) if (docs.containsKey(id)) heads.put(id, new Head(docs.get(id).head, docs.get(id).access));
        return heads;
    }
}
