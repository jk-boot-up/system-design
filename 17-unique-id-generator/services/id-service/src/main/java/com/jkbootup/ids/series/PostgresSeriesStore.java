package com.jkbootup.ids.series;

import com.jkbootup.ids.core.IdRange;
import com.jkbootup.ids.core.RangeSource;
import com.jkbootup.ids.core.SegmentAllocator.UnknownTagException;
import org.springframework.jdbc.core.simple.JdbcClient;

public class PostgresSeriesStore implements RangeSource {
    private final JdbcClient jdbc;

    public PostgresSeriesStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** One statement: the row lock orders the nodes, and the commit makes the range theirs before any number of it is used. */
    @Override
    public IdRange reserve(String tag, long size) {
        return jdbc.sql("""
                UPDATE number_series SET next_value = next_value + :size, changed_at = clock_timestamp() WHERE tag = :tag
                RETURNING old.next_value AS from_value, new.next_value AS to_value
                """).param("size", size).param("tag", tag)
                .query((r, i) -> new IdRange(r.getLong("from_value"), r.getLong("to_value"))).optional()
                .orElseThrow(() -> new UnknownTagException(tag));
    }

    /** @return true if the series is new; an existing one is left exactly as it is, so the call can be repeated */
    public boolean create(String tag, long startAt) {
        return jdbc.sql("INSERT INTO number_series (tag, next_value) VALUES (:tag, :start) ON CONFLICT (tag) DO NOTHING")
                .param("tag", tag).param("start", startAt).update() == 1;
    }
}
