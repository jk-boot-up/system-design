package com.jkbootup.feed.store;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;

@Repository
public class FeedStore {
    public record Post(long id, String author, String body, Instant createdAt) {}

    public record Followee(String id, int followerCount) {}

    private final JdbcClient db;
    private final TransactionTemplate tx;
    private final Clock clock;

    public FeedStore(JdbcClient db, TransactionTemplate tx, Clock clock) {
        this.db = db;
        this.tx = tx;
        this.clock = clock;
    }

    public void ensureUser(String id) {
        db.sql("INSERT INTO users (id, created_at) VALUES (:id, :now) ON CONFLICT (id) DO NOTHING").param("id", id).param("now", Timestamp.from(clock.instant())).update();
    }

    /** @return true if the follow was new */
    public boolean follow(String follower, String followee) {
        ensureUser(follower);
        ensureUser(followee);
        return Boolean.TRUE.equals(tx.execute(s -> {
            int n = db.sql("INSERT INTO follows (follower, followee, created_at) VALUES (:a, :b, :now) ON CONFLICT DO NOTHING").param("a", follower).param("b", followee).param("now", Timestamp.from(clock.instant())).update();
            if (n == 0) return false;
            db.sql("UPDATE users SET follower_count = follower_count + 1 WHERE id = :b").param("b", followee).update();
            db.sql("UPDATE users SET following_count = following_count + 1 WHERE id = :a").param("a", follower).update();
            return true;
        }));
    }

    /** @return true if a follow was removed */
    public boolean unfollow(String follower, String followee) {
        return Boolean.TRUE.equals(tx.execute(s -> {
            int n = db.sql("DELETE FROM follows WHERE follower = :a AND followee = :b").param("a", follower).param("b", followee).update();
            if (n == 0) return false;
            db.sql("UPDATE users SET follower_count = follower_count - 1 WHERE id = :b").param("b", followee).update();
            db.sql("UPDATE users SET following_count = following_count - 1 WHERE id = :a").param("a", follower).update();
            return true;
        }));
    }

    public int followerCount(String id) {
        return db.sql("SELECT follower_count FROM users WHERE id = :id").param("id", id).query(Integer.class).optional().orElse(0);
    }

    public int followingCount(String id) {
        return db.sql("SELECT following_count FROM users WHERE id = :id").param("id", id).query(Integer.class).optional().orElse(0);
    }

    /** Followers of an author, in pages (keyset on the follower id): the fan-out reads them {@code limit} at a time. */
    public List<String> followersPage(String author, String afterFollower, int limit) {
        return db.sql("SELECT follower FROM follows WHERE followee = :a AND follower > :after ORDER BY follower LIMIT :l")
                .param("a", author).param("after", afterFollower == null ? "" : afterFollower).param("l", limit).query(String.class).list();
    }

    public List<Followee> followees(String user) {
        return db.sql("SELECT f.followee, coalesce(u.follower_count, 0) FROM follows f LEFT JOIN users u ON u.id = f.followee WHERE f.follower = :u")
                .param("u", user).query((rs, i) -> new Followee(rs.getString(1), rs.getInt(2))).list();
    }

    public void insertPost(long id, String author, String body, Instant at) {
        ensureUser(author);
        db.sql("INSERT INTO posts (id, author, body, created_at) VALUES (:id, :a, :b, :t)").param("id", id).param("a", author).param("b", body).param("t", Timestamp.from(at)).update();
    }

    public boolean deletePost(long id, String author) {
        return db.sql("UPDATE posts SET deleted = true WHERE id = :id AND author = :a AND NOT deleted").param("id", id).param("a", author).update() == 1;
    }

    public Map<Long, Post> postsByIds(List<Long> ids) {
        if (ids.isEmpty()) return Map.of();
        Map<Long, Post> out = new HashMap<>();
        db.sql("SELECT id, author, body, created_at FROM posts WHERE id = ANY(:ids) AND NOT deleted").param("ids", ids.toArray(new Long[0]))
                .query((rs, i) -> new Post(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getTimestamp(4).toInstant())).list().forEach(p -> out.put(p.id(), p));
        return out;
    }

    /** Newest posts of the given authors with id below {@code beforeId} (null = from the newest). */
    public List<Post> recentPostsByAuthors(List<String> authors, Long beforeId, int limit) {
        if (authors.isEmpty()) return List.of();
        return db.sql("SELECT id, author, body, created_at FROM posts WHERE author = ANY(:a) AND NOT deleted AND id < :before ORDER BY id DESC LIMIT :l")
                .param("a", authors.toArray(new String[0])).param("before", beforeId == null ? Long.MAX_VALUE : beforeId).param("l", limit)
                .query((rs, i) -> new Post(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getTimestamp(4).toInstant())).list();
    }

    public List<Long> recentPostIds(String author, int limit) {
        return new ArrayList<>(db.sql("SELECT id FROM posts WHERE author = :a AND NOT deleted ORDER BY id DESC LIMIT :l").param("a", author).param("l", limit).query(Long.class).list());
    }
}
