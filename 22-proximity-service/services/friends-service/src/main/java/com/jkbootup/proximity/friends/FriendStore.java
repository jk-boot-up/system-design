package com.jkbootup.proximity.friends;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class FriendStore {
    public enum Mode { EXACT, APPROXIMATE, OFF }

    /** Nobody shares anything before they say so: the default is OFF. */
    public record Sharing(Mode mode, long epoch) { static final Sharing DEFAULT = new Sharing(Mode.OFF, 0); }

    private final JdbcClient db;

    FriendStore(JdbcClient db) { this.db = db; }

    /** @return whether the two are friends now, that is, whether the other side had asked before */
    public boolean link(String from, String to) {
        db.sql("INSERT INTO friend_links (from_user, to_user) VALUES (?, ?) ON CONFLICT DO NOTHING").params(from, to).update();
        return db.sql("SELECT EXISTS (SELECT 1 FROM friend_links WHERE from_user = ? AND to_user = ?)").params(to, from).query(Boolean.class).single();
    }

    /** Ends it for both sides: one is enough to end it. */
    public void unlink(String a, String b) {
        db.sql("DELETE FROM friend_links WHERE (from_user = ? AND to_user = ?) OR (from_user = ? AND to_user = ?)").params(a, b, b, a).update();
    }

    public Set<String> friendsOf(String user) { return friendsOf(Set.of(user)).get(user); }

    /** For many people in one statement: the reconciler asks for everybody on this node. */
    public Map<String, Set<String>> friendsOf(Collection<String> users) {
        Map<String, Set<String>> out = new HashMap<>();
        users.forEach(u -> out.put(u, new HashSet<>()));
        db.sql("SELECT a.from_user, a.to_user FROM friend_links a JOIN friend_links b ON b.from_user = a.to_user AND b.to_user = a.from_user WHERE a.from_user = ANY(?)")
            .param(users.toArray(String[]::new)).query(r -> { out.get(r.getString(1)).add(r.getString(2)); });
        return out;
    }

    public Sharing sharing(String user) {
        return db.sql("SELECT mode, epoch FROM sharing WHERE user_id = ?").param(user).query((r, i) -> new Sharing(Mode.valueOf(r.getString(1)), r.getLong(2))).optional().orElse(Sharing.DEFAULT);
    }

    public Sharing share(String user, Mode mode) {
        return db.sql("INSERT INTO sharing (user_id, mode, epoch) VALUES (?, ?, 1) ON CONFLICT (user_id) DO UPDATE SET mode = excluded.mode, epoch = sharing.epoch + 1 RETURNING mode, epoch")
            .params(user, mode.name()).query((r, i) -> new Sharing(Mode.valueOf(r.getString(1)), r.getLong(2))).single();
    }
}
