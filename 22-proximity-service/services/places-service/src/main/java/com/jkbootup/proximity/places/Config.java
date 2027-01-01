package com.jkbootup.proximity.places;

import com.jkbootup.proximity.geo.CellIndex;
import com.jkbootup.proximity.geo.GeohashIndex;
import com.jkbootup.proximity.geo.QuadtreeIndex;
import com.jkbootup.proximity.geo.SpatialIndex;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.time.Clock;
import javax.sql.DataSource;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;

@Configuration
class Config {
    @Bean Clock clock() { return Clock.systemUTC(); }

    @Bean Tokens tokens(PlacesProperties p, Clock clock) { return new Tokens(p.tokenSecret(), p.tokenTtl(), clock); }

    /** The index that serves searches. All three give the same answers, so changing it is a restart and not a migration. */
    @Bean SpatialIndex servingIndex(PlacesProperties p) { return create(p.index()); }

    static SpatialIndex create(String name) {
        return switch (name) {
            case "cells" -> new CellIndex();
            case "geohash" -> new GeohashIndex();
            case "quadtree" -> new QuadtreeIndex();
            default -> throw new IllegalArgumentException("places.index must be cells, geohash or quadtree, not " + name);
        };
    }

    /** Where the index feed and the details are read. Not a DataSource bean: Flyway and the writes must never pick the replica by accident. */
    record Reader(JdbcClient jdbc, AutoCloseable pool) implements AutoCloseable {
        @Override public void close() throws Exception { pool.close(); }
    }

    @Bean Reader reader(PlacesProperties p, DataSourceProperties db, DataSource primary) {
        if (p.readUrl() == null || p.readUrl().isBlank()) return new Reader(JdbcClient.create(primary), () -> {});
        HikariConfig c = new HikariConfig();
        c.setJdbcUrl(p.readUrl());
        c.setUsername(db.determineUsername());
        c.setPassword(db.determinePassword());
        c.setReadOnly(true);
        c.setMaximumPoolSize(10);
        c.setConnectionTimeout(1_000);
        c.setPoolName("replica");
        c.addDataSourceProperty("socketTimeout", "5");
        HikariDataSource pool = new HikariDataSource(c);
        return new Reader(JdbcClient.create(pool), pool);
    }
}
