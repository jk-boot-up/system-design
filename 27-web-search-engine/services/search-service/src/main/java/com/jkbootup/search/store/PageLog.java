package com.jkbootup.search.store;

import com.jkbootup.search.core.index.PageDoc;
import com.jkbootup.search.core.index.PriorTable;
import java.sql.Array;
import java.sql.PreparedStatement;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The page log in PostgreSQL: the one place that must not lose data. Everything on the leaves can be built again from it.
 *
 * <p>Change numbers come from a counter row per shard, not from a sequence. A database sequence hands out 7 and 8 to two writers, 8 may commit first, a
 * reader takes it, remembers "8 seen" and never sees 7. The row lock makes the second writer wait until the first has committed.
 */
@Repository
public class PageLog {
    public enum Outcome { CREATED, UPDATED, UNCHANGED, DELETED }

    public record Written(Outcome outcome, int shard, long sequence) { }
    public record Change(long sequence, long pageId, boolean deleted, PageDoc page) { }
    public record NewPage(PageDoc page, long[] links) { }

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    public PageLog(JdbcTemplate jdbc, TransactionTemplate tx) { this.jdbc = jdbc; this.tx = tx; jdbc.setQueryTimeout(10); }

    public void createShards(int shards) {
        for (int s = 0; s < shards; s++) jdbc.update("INSERT INTO shard_head (shard) VALUES (?) ON CONFLICT DO NOTHING", s);
        int have = jdbc.queryForObject("SELECT count(*) FROM shard_head", Integer.class);
        if (have != shards) throw new IllegalStateException("the log was made for " + have + " shards, not " + shards + "; see the runbook on resharding");
    }

    /** Writes a crawl of a page. Sending the same crawl again, or an older one, changes nothing: the crawl time decides, not the arrival. */
    public Written put(PageDoc page, long[] links, int shards) {
        int shard = PageDoc.shardOf(page.pageId(), shards);
        return tx.execute(s -> {
            long sequence = lockAndCount(shard, 1);
            List<Object[]> old = jdbc.query("SELECT crawled_at, deleted, url FROM page WHERE page_id = ?", (r, i) -> new Object[] {r.getLong(1), r.getBoolean(2), r.getString(3)}, page.pageId());
            if (!old.isEmpty()) {
                if (!old.getFirst()[2].equals(page.url())) throw new IllegalStateException("two addresses share the id " + page.pageId());
                if ((long) old.getFirst()[0] >= page.crawledAt()) { s.setRollbackOnly(); return new Written(Outcome.UNCHANGED, shard, sequence - 1); }
            }
            insert(List.of(new NewPage(page, links)), shard, sequence);
            return new Written(old.isEmpty() || (boolean) old.getFirst()[1] ? Outcome.CREATED : Outcome.UPDATED, shard, sequence);
        });
    }

    /** A deletion stays as a row, so that a copy which was away learns of it, and so that a late old crawl does not bring the page back. */
    public Written delete(long pageId, long crawledAt, int shards) {
        int shard = PageDoc.shardOf(pageId, shards);
        return tx.execute(s -> {
            long sequence = lockAndCount(shard, 1);
            int n = jdbc.update("UPDATE page SET deleted = true, sequence = ?, crawled_at = ?, title = '', body = '', links = '{}' WHERE page_id = ? AND crawled_at < ? AND NOT deleted",
                    sequence, crawledAt, pageId, crawledAt);
            if (n == 0) { s.setRollbackOnly(); return new Written(Outcome.UNCHANGED, shard, sequence - 1); }
            return new Written(Outcome.DELETED, shard, sequence);
        });
    }

    /** Many new pages of one shard in one transaction, for the builder. */
    public void putAll(int shard, List<NewPage> pages) {
        tx.executeWithoutResult(s -> insert(pages, shard, lockAndCount(shard, pages.size()) - pages.size() + 1));
    }

    private long lockAndCount(int shard, int n) {
        Long after = jdbc.queryForObject("UPDATE shard_head SET sequence = sequence + ? WHERE shard = ? RETURNING sequence", Long.class, n, shard);
        return after;
    }

    private void insert(List<NewPage> pages, int shard, long firstSequence) {
        jdbc.execute((java.sql.Connection c) -> {
            try (PreparedStatement p = c.prepareStatement("""
                    INSERT INTO page (page_id, shard, sequence, url, title, body, links, crawled_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT (page_id) DO UPDATE SET sequence = excluded.sequence, title = excluded.title, body = excluded.body, links = excluded.links,
                        crawled_at = excluded.crawled_at, deleted = false""")) {
                long sequence = firstSequence;
                for (NewPage n : pages) {
                    Array links = c.createArrayOf("bigint", java.util.Arrays.stream(n.links()).boxed().toArray());
                    p.setLong(1, n.page().pageId()); p.setInt(2, shard); p.setLong(3, sequence++); p.setString(4, n.page().url()); p.setString(5, n.page().title());
                    p.setString(6, n.page().body()); p.setArray(7, links); p.setLong(8, n.page().crawledAt());
                    p.addBatch();
                }
                p.executeBatch();
            }
            return null;
        });
    }

    /** What a leaf reads again and again: the next changes of its shard. */
    public List<Change> after(int shard, long sequence, int limit) {
        return jdbc.query("SELECT sequence, page_id, deleted, url, title, body, crawled_at FROM page WHERE shard = ? AND sequence > ? ORDER BY sequence LIMIT ?", (r, i) -> {
            boolean deleted = r.getBoolean(3);
            return new Change(r.getLong(1), r.getLong(2), deleted, deleted ? null : PageDoc.of(r.getString(4), r.getString(5), r.getString(6), r.getLong(7)));
        }, shard, sequence, limit);
    }

    public long head(int shard) { return jdbc.queryForObject("SELECT sequence FROM shard_head WHERE shard = ?", Long.class, shard); }

    public long countPages() { return jdbc.queryForObject("SELECT count(*) FROM page", Long.class); }

    // ---------- links and ranks ----------

    public record Links(long[] ids, long[][] links) { }

    public Links links() {
        List<Long> ids = new ArrayList<>();
        List<long[]> links = new ArrayList<>();
        tx.executeWithoutResult(s -> {
            JdbcTemplate stream = new JdbcTemplate(jdbc.getDataSource());
            stream.setFetchSize(2000);                            // inside a transaction the driver then really streams
            stream.query("SELECT page_id, links FROM page WHERE NOT deleted", r -> {
                ids.add(r.getLong(1));
                Long[] to = (Long[]) r.getArray(2).getArray();
                long[] l = new long[to.length];
                for (int i = 0; i < l.length; i++) l[i] = to[i];
                links.add(l);
            });
        });
        return new Links(ids.stream().mapToLong(Long::longValue).toArray(), links.toArray(long[][]::new));
    }

    public long saveRanks(long[] ids, double[] relative, int links, int rounds, int shards) {
        return tx.execute(s -> {
            jdbc.update("DELETE FROM page_rank");
            List<Integer> all = new ArrayList<>(ids.length);
            for (int i = 0; i < ids.length; i++) all.add(i);
            jdbc.batchUpdate("INSERT INTO page_rank (page_id, shard, rank) VALUES (?, ?, ?)", all, 1000, (p, i) -> {
                p.setLong(1, ids[i]); p.setInt(2, PageDoc.shardOf(ids[i], shards)); p.setDouble(3, relative[i]);
            });
            return jdbc.queryForObject("INSERT INTO rank_run (pages, links, rounds) VALUES (?, ?, ?) RETURNING version", Long.class, ids.length, links, rounds);
        });
    }

    public OptionalLong rankVersion() {
        Long v = jdbc.queryForObject("SELECT max(version) FROM rank_run", Long.class);
        return v == null ? OptionalLong.empty() : OptionalLong.of(v);
    }

    public PriorTable priors(int shard, long version) {
        List<Long> ids = new ArrayList<>();
        List<Double> ranks = new ArrayList<>();
        jdbc.query("SELECT page_id, rank FROM page_rank WHERE shard = ? ORDER BY page_id", r -> { ids.add(r.getLong(1)); ranks.add(r.getDouble(2)); }, shard);
        return PriorTable.of(ids.stream().mapToLong(Long::longValue).toArray(), ranks.stream().mapToDouble(Double::doubleValue).toArray(), version);
    }
}
