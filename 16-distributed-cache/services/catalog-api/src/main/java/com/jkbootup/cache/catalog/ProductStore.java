package com.jkbootup.cache.catalog;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class ProductStore {
    record Due(long id, String cacheKey) {
    }

    private final JdbcClient db;
    private final int slowQueryMillis;

    ProductStore(JdbcClient db, CatalogProperties properties) {
        this.db = db;
        this.slowQueryMillis = properties.slowQueryMillis();
    }

    Optional<Product> find(long id) {
        if (slowQueryMillis > 0)
            db.sql("SELECT 1 FROM pg_sleep(:s)").param("s", slowQueryMillis / 1000.0).query(Integer.class).single();
        return db.sql("SELECT id, name, description, price_cents, version FROM products WHERE id = :id").param("id", id).query(Product.class).optional();
    }

    /** The new version, or empty when nothing changed: the same request sent twice changes nothing the second time. */
    Optional<Long> update(long id, String name, long priceCents) {
        return db.sql("""
                UPDATE products SET name = :name, price_cents = :price, version = version + 1, updated_at = now()
                WHERE id = :id AND (name, price_cents) IS DISTINCT FROM (:name, :price) RETURNING version""")
                .param("id", id).param("name", name).param("price", priceCents).query(Long.class).optional();
    }

    Optional<Long> version(long id) {
        return db.sql("SELECT version FROM products WHERE id = :id").param("id", id).query(Long.class).optional();
    }

    void rememberInvalidation(String key, Duration after) {
        db.sql("INSERT INTO cache_invalidations (cache_key, not_before) VALUES (:key, now() + :ms * interval '1 millisecond')")
                .param("key", key).param("ms", after.toMillis()).update();
    }

    /** Takes rows that no other instance is working on; they stay locked until the transaction ends. */
    List<Due> takeDue(int limit) {
        return db.sql("SELECT id, cache_key FROM cache_invalidations WHERE not_before <= now() ORDER BY not_before LIMIT :n FOR UPDATE SKIP LOCKED")
                .param("n", limit).query(Due.class).list();
    }

    void done(long id) {
        db.sql("DELETE FROM cache_invalidations WHERE id = :id").param("id", id).update();
    }

    void retryLater(long id) {
        db.sql("UPDATE cache_invalidations SET attempts = attempts + 1, not_before = now() + least(30, power(2, least(attempts, 5))) * interval '1 second' WHERE id = :id")
                .param("id", id).update();
    }

    long pendingInvalidations() {
        return db.sql("SELECT count(*) FROM cache_invalidations").query(Long.class).single();
    }

    void seed(int products) {
        db.sql("""
                INSERT INTO products (id, name, description, price_cents)
                SELECT i, 'Product ' || i, repeat('A sentence about product ' || i || '. ', 10), 100 + (i * 37) % 90000
                FROM generate_series(1, :n) i ON CONFLICT DO NOTHING""").param("n", products).update();
    }
}
