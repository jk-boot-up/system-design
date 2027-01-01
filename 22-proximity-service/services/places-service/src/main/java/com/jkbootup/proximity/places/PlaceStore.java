package com.jkbootup.proximity.places;

import com.jkbootup.proximity.geo.Answer;
import com.jkbootup.proximity.geo.Point;
import com.jkbootup.proximity.geo.Query;
import com.jkbootup.proximity.places.Config.Reader;
import com.jkbootup.proximity.world.World;
import java.io.IOException;
import java.io.StringReader;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.postgresql.PGConnection;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;

@Repository
public class PlaceStore {
    private static final RowMapper<Place> PLACE = (r, i) -> new Place(r.getLong("id"), r.getString("name"), r.getString("category"), r.getDouble("lat"), r.getDouble("lng"), r.getInt("version"));

    /** One changed row: what the index has to know, and whether the place is gone. */
    public record Change(Point point, boolean deleted) {}

    /** Rows changed by transactions in {@code [from, to)}. The next read starts at {@code to}. */
    public record Changes(long to, List<Change> rows) {}

    public record Created(Place place, boolean repeated) {}

    private final JdbcClient primary, reader;
    private final DataSource dataSource;
    private final TransactionTemplate tx;

    PlaceStore(DataSource dataSource, Reader reader, TransactionTemplate tx) {
        this.primary = JdbcClient.create(dataSource);
        this.reader = reader.jdbc();
        this.dataSource = dataSource;
        this.tx = tx;
    }

    /** The key makes a repeated request harmless: the unique column decides, also when both requests arrive at the same moment on two nodes. */
    public Created create(String owner, Place.Draft d, String key) {
        String scoped = owner + ":" + key;                                // one owner's key must not reveal another owner's place
        Optional<Place> made = primary.sql("INSERT INTO places (owner, name, category, lat, lng, idempotency_key) VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT (idempotency_key) DO NOTHING RETURNING *")
            .params(owner, d.name(), d.category(), d.lat(), d.lng(), scoped).query(PLACE).optional();
        return made.map(p -> new Created(p, false))
            .orElseGet(() -> new Created(primary.sql("SELECT * FROM places WHERE idempotency_key = ?").param(scoped).query(PLACE).single(), true));
    }

    /** Empty when the version is not the current one, the place is gone or belongs to somebody else. */
    public Optional<Place> update(String owner, long id, int version, Place.Draft d) {
        return primary.sql("UPDATE places SET name = ?, category = ?, lat = ?, lng = ? WHERE id = ? AND version = ? AND owner = ? AND NOT deleted RETURNING *")
            .params(d.name(), d.category(), d.lat(), d.lng(), id, version, owner).query(PLACE).optional();
    }

    public boolean delete(String owner, long id) {
        return primary.sql("UPDATE places SET deleted = true WHERE id = ? AND owner = ? AND NOT deleted").params(id, owner).update() == 1;
    }

    /** From the primary: an owner who has just saved wants to see what they saved. */
    public Optional<Place> find(long id) { return primary.sql("SELECT * FROM places WHERE id = ? AND NOT deleted").param(id).query(PLACE).optional(); }

    public Optional<String> owner(long id) { return primary.sql("SELECT owner FROM places WHERE id = ? AND NOT deleted").param(id).query(String.class).optional(); }

    public List<Place> findAll(Collection<Long> ids) {
        return reader.sql("SELECT * FROM places WHERE id = ANY(?) AND NOT deleted").param(ids.toArray(Long[]::new)).query(PLACE).list();
    }

    /** The oldest transaction still running. Everything before it is finished: either visible to us or rolled back for ever. */
    public long horizon() { return reader.sql("SELECT pg_snapshot_xmin(pg_current_snapshot())::text::bigint").query(Long.class).single(); }

    public Changes changesSince(long from) {
        // One statement, one snapshot: the horizon and the rows belong together.
        List<Change> rows = new ArrayList<>();
        long[] to = {from};
        reader.sql("""
            WITH h AS MATERIALIZED (SELECT pg_snapshot_xmin(pg_current_snapshot()) AS x)
            SELECT h.x::text::bigint AS horizon, p.id, p.lat, p.lng, p.category, p.version, p.deleted
            FROM h LEFT JOIN places p ON p.changed_by_tx >= ?::text::xid8 AND p.changed_by_tx < h.x""").param(Long.toString(from)).query(r -> {
                to[0] = Math.max(from, r.getLong("horizon"));             // a replica that lags may be behind what we already know
                if (r.getObject("id") != null) rows.add(new Change(new Point(r.getLong("id"), r.getDouble("lat"), r.getDouble("lng"), World.CATEGORIES.indexOf(r.getString("category")), r.getInt("version")), r.getBoolean("deleted")));
            });
        return new Changes(to[0], rows);
    }

    public void loadAll(Consumer<Point> sink) {
        // Keyset pages keep memory small and hold no long transaction, which would stop the horizon for every other node.
        long last = 0;
        while (true) {
            List<Point> page = reader.sql("SELECT id, lat, lng, category, version FROM places WHERE id > ? AND NOT deleted ORDER BY id LIMIT 20000").param(last)
                .query((r, i) -> new Point(r.getLong(1), r.getDouble(2), r.getDouble(3), World.CATEGORIES.indexOf(r.getString(4)), r.getInt(5))).list();
            page.forEach(sink);
            if (page.size() < 20_000) return;
            last = page.getLast().id();
        }
    }

    /** The same question to PostGIS, on the same sphere, for the comparison and as the way out when there is no index. */
    public Answer within(Query q) {
        List<Answer.Hit> hits = new ArrayList<>();
        int[] matched = {0};
        String category = q.tag() == Query.ANY ? null : World.CATEGORIES.get(q.tag());
        reader.sql("""
            SELECT id, lat, lng, category, version, ST_Distance(location, c, false) AS d, count(*) OVER () AS matched
            FROM places, (SELECT ST_SetSRID(ST_MakePoint(:lng, :lat), 4326)::geography AS c) q
            WHERE NOT deleted AND ST_DWithin(location, c, :radius, false) AND (:category::text IS NULL OR category = :category)
            ORDER BY d, id LIMIT :limit""")
            .param("lng", q.centre().lng()).param("lat", q.centre().lat()).param("radius", q.radius()).param("category", category).param("limit", q.limit())
            .query(r -> {
                matched[0] = r.getInt("matched");
                hits.add(new Answer.Hit(new Point(r.getLong("id"), r.getDouble("lat"), r.getDouble("lng"), World.CATEGORIES.indexOf(r.getString("category")), r.getInt("version")), r.getDouble("d")));
            });
        return new Answer(hits, matched[0], 0, 0);
    }

    /** Fills an empty table with the generated world. Two nodes start together: the lock lets one of them do it while the other waits. */
    public int seed(int count) {
        Integer n = tx.execute(status -> {
            primary.sql("SELECT pg_advisory_xact_lock(2200)").query(r -> {});
            if (primary.sql("SELECT EXISTS (SELECT 1 FROM places)").query(Boolean.class).single()) return 0;
            StringBuilder csv = new StringBuilder(count * 60);
            World.generate(count, 22, s -> csv.append("world,").append(s.name()).append(',').append(s.category()).append(',').append(s.lat()).append(',').append(s.lng()).append('\n'));
            Connection c = org.springframework.jdbc.datasource.DataSourceUtils.getConnection(dataSource);
            try {
                int usual = c.getNetworkTimeout();
                c.setNetworkTimeout(Runnable::run, 300_000);              // building the index over all rows takes longer than any request may
                c.unwrap(PGConnection.class).getCopyAPI().copyIn("COPY places (owner, name, category, lat, lng) FROM STDIN WITH (FORMAT csv)", new StringReader(csv.toString()));
                c.setNetworkTimeout(Runnable::run, usual);
            } catch (SQLException | IOException e) {
                throw new IllegalStateException("the generated world could not be stored", e);
            } finally {
                org.springframework.jdbc.datasource.DataSourceUtils.releaseConnection(c, dataSource);
            }
            return count;
        });
        if (n != null && n > 0) primary.sql("ANALYZE places").update();
        return n == null ? 0 : n;
    }
}
