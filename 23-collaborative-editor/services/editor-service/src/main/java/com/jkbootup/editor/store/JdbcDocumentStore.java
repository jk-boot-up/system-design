package com.jkbootup.editor.store;

import com.jkbootup.editor.core.Codec;
import com.jkbootup.editor.core.Id;
import com.jkbootup.editor.core.Op;
import com.jkbootup.editor.core.Side;
import com.jkbootup.editor.core.Update;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Repository
public class JdbcDocumentStore implements DocumentStore {
    private static final String DOCUMENT = "SELECT d.id, d.title, d.owner, d.head_seq, d.snapshot_seq, d.created_at, d.updated_at FROM document d ";

    private final JdbcClient db;
    private final JdbcTemplate batch;
    private final TransactionTemplate tx;

    public JdbcDocumentStore(JdbcClient db, JdbcTemplate batch, PlatformTransactionManager transactions) {
        this.db = db;
        this.batch = batch;
        this.tx = new TransactionTemplate(transactions);
    }

    @Override
    public Created create(String owner, String title, String text, String idempotencyKey) {
        return tx.execute(status -> {
            UUID id = UUID.randomUUID();
            int fresh = db.sql("INSERT INTO document (id, title, owner, idempotency_key) VALUES (?, ?, ?, ?) ON CONFLICT (owner, idempotency_key) DO NOTHING")
                    .params(id, title, owner, idempotencyKey).update();
            if (fresh == 0) {
                return new Created(db.sql(DOCUMENT + "WHERE d.owner = ? AND d.idempotency_key = ?").params(owner, idempotencyKey)
                        .query(JdbcDocumentStore::document).single(), false);
            }
            db.sql("INSERT INTO document_member (document_id, user_id, role) VALUES (?, ?, 'OWNER')").params(id, owner).update();
            if (text != null && !text.isEmpty()) {
                int site = newSite(id, owner);
                append(id, log -> log.append(Update.of(site, new Op.Insert(0, Id.ROOT, Side.RIGHT, text))));
            }
            return new Created(find(id).orElseThrow(), true);
        });
    }

    @Override
    public Optional<Document> find(UUID document) {
        return db.sql(DOCUMENT + "WHERE d.id = ?").param(document).query(JdbcDocumentStore::document).optional();
    }

    @Override
    public List<Document> visibleTo(String user) {
        return db.sql(DOCUMENT + "JOIN document_member m ON m.document_id = d.id WHERE m.user_id = ? ORDER BY d.updated_at DESC LIMIT 100")
                .param(user).query(JdbcDocumentStore::document).list();
    }

    @Override
    public boolean delete(UUID document) {
        return db.sql("DELETE FROM document WHERE id = ?").param(document).update() == 1;
    }

    @Override
    public Optional<Role> role(UUID document, String user) {
        return db.sql("SELECT role FROM document_member WHERE document_id = ? AND user_id = ?").params(document, user).query(String.class).optional().map(Role::valueOf);
    }

    @Override
    public void setRole(UUID document, String user, Role role) {
        tx.executeWithoutResult(status -> {
            if (role == null) {
                db.sql("DELETE FROM document_member WHERE document_id = ? AND user_id = ?").params(document, user).update();
            } else {
                db.sql("INSERT INTO document_member (document_id, user_id, role) VALUES (?, ?, ?) ON CONFLICT (document_id, user_id) DO UPDATE SET role = EXCLUDED.role")
                        .params(document, user, role.name()).update();
            }
            db.sql("UPDATE document SET access_version = access_version + 1 WHERE id = ?").param(document).update();
        });
    }

    @Override
    public int newSite(UUID document, String user) {
        return db.sql("""
                WITH taken AS (UPDATE document SET next_site = next_site + 1 WHERE id = ? RETURNING id, next_site - 1 AS site)
                INSERT INTO document_site (document_id, site, user_id) SELECT id, site, ? FROM taken RETURNING site""")
                .params(document, user).query(Integer.class).single();
    }

    @Override
    public Optional<String> siteOwner(UUID document, int site) {
        return db.sql("SELECT user_id FROM document_site WHERE document_id = ? AND site = ?").params(document, site).query(String.class).optional();
    }

    @Override
    public List<Snapshot> snapshots(UUID document) {
        return db.sql("SELECT seq, body FROM document_snapshot WHERE document_id = ? ORDER BY seq DESC").param(document)
                .query((rs, n) -> new Snapshot(rs.getLong(1), rs.getBytes(2))).list();
    }

    @Override
    public List<Stored> updatesAfter(UUID document, long seq, int limit) {
        return db.sql("SELECT seq, body FROM document_update WHERE document_id = ? AND seq > ? ORDER BY seq LIMIT ?").params(document, seq, limit)
                .query((rs, n) -> new Stored(rs.getLong(1), Codec.decodeUpdate(rs.getBytes(2)))).list();
    }

    @Override
    public <T> T append(UUID document, Function<LockedLog, T> block) {
        return tx.execute(status -> {
            // The row lock makes sequence numbers visible in order: whoever sees 12 can be sure that 11 is committed.
            long head = db.sql("SELECT head_seq FROM document WHERE id = ? FOR UPDATE").param(document).query(Long.class).optional()
                    .orElseThrow(() -> new NoSuchElementException("document " + document));
            Transaction log = new Transaction(document, head);
            T result = block.apply(log);
            log.write();
            return result;
        });
    }

    private final class Transaction implements LockedLog {
        private final UUID document;
        private final long head;
        private final List<Object[]> rows = new ArrayList<>();

        Transaction(UUID document, long head) {
            this.document = document;
            this.head = head;
        }

        @Override
        public long headSeq() {
            return head;
        }

        @Override
        public List<Stored> after(long seq) {
            return updatesAfter(document, seq, Integer.MAX_VALUE);
        }

        @Override
        public long append(Update u) {
            long seq = head + rows.size() + 1;
            rows.add(new Object[] {document, seq, u.site(), u.from(), u.next(), Codec.encode(u)});
            return seq;
        }

        void write() {
            if (rows.isEmpty()) return;
            batch.batchUpdate("INSERT INTO document_update (document_id, seq, site, from_counter, next_counter, body) VALUES (?, ?, ?, ?, ?, ?)", rows);
            db.sql("UPDATE document SET head_seq = ?, updated_at = now() WHERE id = ?").params(head + rows.size(), document).update();
        }
    }

    @Override
    public void saveSnapshot(UUID document, Snapshot s) {
        tx.executeWithoutResult(status -> {
            db.sql("INSERT INTO document_snapshot (document_id, seq, body) VALUES (?, ?, ?) ON CONFLICT (document_id, seq) DO NOTHING")
                    .params(document, s.seq(), s.body()).update();
            db.sql("UPDATE document SET snapshot_seq = GREATEST(snapshot_seq, ?) WHERE id = ?").params(s.seq(), document).update();
            List<Long> kept = db.sql("SELECT seq FROM document_snapshot WHERE document_id = ? ORDER BY seq DESC LIMIT 2").param(document).query(Long.class).list();
            if (kept.size() < 2) return;        // the whole log stays until there are two snapshots to fall back on
            db.sql("DELETE FROM document_snapshot WHERE document_id = ? AND seq < ?").params(document, kept.get(1)).update();
            db.sql("DELETE FROM document_update WHERE document_id = ? AND seq <= ?").params(document, kept.get(1)).update();
        });
    }

    @Override
    public Map<UUID, Head> heads(Collection<UUID> documents) {
        Map<UUID, Head> heads = new HashMap<>();
        db.sql("SELECT id, head_seq, access_version FROM document WHERE id = ANY(?)").param(documents.toArray(UUID[]::new))
                .query(rs -> {
                    heads.put(rs.getObject(1, UUID.class), new Head(rs.getLong(2), rs.getInt(3)));
                });
        return heads;
    }

    private static Document document(ResultSet rs, int row) throws SQLException {
        return new Document(rs.getObject("id", UUID.class), rs.getString("title"), rs.getString("owner"), rs.getLong("head_seq"), rs.getLong("snapshot_seq"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(), rs.getObject("updated_at", OffsetDateTime.class).toInstant());
    }
}
