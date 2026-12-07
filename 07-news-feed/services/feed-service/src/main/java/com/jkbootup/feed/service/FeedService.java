package com.jkbootup.feed.service;

import com.jkbootup.feed.FeedProperties;
import com.jkbootup.feed.cache.TimelineCache;
import com.jkbootup.feed.core.Merge;
import com.jkbootup.feed.core.SnowflakeId;
import com.jkbootup.feed.store.FeedStore;
import com.jkbootup.feed.store.FeedStore.Followee;
import com.jkbootup.feed.store.FeedStore.Post;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * The hybrid feed. <b>Push</b> (fan-out on write) for ordinary authors: a new post id is added to each follower's cached timeline,
 * so reading is one Redis range query. <b>Pull</b> (fan-out on read) for celebrities: their posts are NOT copied to millions of
 * timelines; they are fetched from the database at read time and merged in. The cut-off is {@code feed.celebrity-threshold} followers.
 * Redis is only a cache of the push side: if it is lost, timelines are rebuilt from the database.
 */
@Service
public class FeedService {
    private static final Logger log = LoggerFactory.getLogger(FeedService.class);

    public static class ApiException extends RuntimeException {
        public final int status;
        public final String code;
        public ApiException(int status, String code, String message) { super(message); this.status = status; this.code = code; }
    }

    public record Page(List<Post> posts, Long nextCursor) {}

    private final FeedStore store;
    private final TimelineCache cache;
    private final FeedProperties props;
    private final SnowflakeId ids;
    private final Clock clock;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final Semaphore fanoutSlots;
    private final AtomicInteger pending = new AtomicInteger();

    public FeedService(FeedStore store, TimelineCache cache, FeedProperties props, SnowflakeId ids, Clock clock) {
        this.store = store;
        this.cache = cache;
        this.props = props;
        this.ids = ids;
        this.clock = clock;
        this.fanoutSlots = new Semaphore(props.fanoutWorkers());
    }

    public boolean isCelebrity(int followerCount) { return followerCount >= props.celebrityThreshold(); }

    // ---- writing
    public Post post(String author, String body) {
        if (body == null || body.isBlank()) throw new ApiException(400, "EMPTY_POST", "the post is empty");
        if (body.length() > props.maxPostChars()) throw new ApiException(400, "POST_TOO_LONG", "at most " + props.maxPostChars() + " characters");
        long id = ids.next();
        var post = new Post(id, author, body, clock.instant());
        store.insertPost(id, author, body, post.createdAt());
        if (!isCelebrity(store.followerCount(author))) {
            pending.incrementAndGet();
            executor.submit(() -> {
                try {
                    fanOut(author, id);
                } finally {
                    pending.decrementAndGet();
                }
            });
        }
        return post;
    }

    /** Pushes the post id into every follower's built timeline, one page of followers at a time. Followers without a built timeline are skipped. */
    void fanOut(String author, long postId) {
        try {
            fanoutSlots.acquire();
            try {
                String after = null;
                while (true) {
                    List<String> page = store.followersPage(author, after, props.fanoutPageSize());
                    for (String follower : page) {
                        try { cache.push(follower, postId); } catch (RuntimeException e) { log.warn("fan-out of {} to {} failed: {}", postId, follower, e.toString()); }
                    }
                    if (page.size() < props.fanoutPageSize()) return;
                    after = page.get(page.size() - 1);
                }
            } finally {
                fanoutSlots.release();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Fan-outs still running (tests and graceful shutdown wait for zero). */
    public int pendingFanouts() { return pending.get(); }

    public boolean deletePost(String author, long id) {
        return store.deletePost(id, author);              // timelines drop it lazily: hydration skips deleted posts
    }

    public void follow(String follower, String followee) {
        if (follower.equals(followee)) throw new ApiException(400, "CANNOT_FOLLOW_SELF", "you cannot follow yourself");
        if (store.followingCount(follower) >= props.maxFollowing()) throw new ApiException(409, "FOLLOW_LIMIT", "you can follow at most " + props.maxFollowing() + " accounts");
        if (store.follow(follower, followee) && !isCelebrity(store.followerCount(followee)) && cache.isBuilt(follower)) {
            cache.addAll(follower, store.recentPostIds(followee, 20));            // so the new account's recent posts show up at once
        }
    }

    public void unfollow(String follower, String followee) {
        if (store.unfollow(follower, followee) && cache.isBuilt(follower)) cache.remove(follower, store.recentPostIds(followee, props.timelineSize()));
    }

    // ---- reading
    public Page feed(String user, Long cursor, int limit) {
        if (limit < 1 || limit > 100) throw new ApiException(400, "INVALID_LIMIT", "limit is 1..100");
        List<Followee> followees = store.followees(user);
        if (!cache.isBuilt(user)) rebuild(user, followees);
        List<String> celebrities = followees.stream().filter(f -> isCelebrity(f.followerCount())).map(Followee::id).toList();

        List<Post> out = new ArrayList<>();
        Long cur = cursor;                       // everything at or above cur has been examined
        boolean more = false;
        for (int round = 0; round < 5; round++) {
            List<Long> pushed = cache.range(user, cur, limit + 1);
            List<Post> pulled = store.recentPostsByAuthors(celebrities, cur, limit + 1);
            Map<Long, Post> byId = new HashMap<>();
            pulled.forEach(p -> byId.put(p.id(), p));
            List<Long> candidates = Merge.newestFirst(cur, limit + 1, pushed, pulled.stream().map(Post::id).toList());
            if (candidates.isEmpty()) { more = false; break; }
            byId.putAll(store.postsByIds(candidates.stream().filter(id -> !byId.containsKey(id)).toList()));      // deleted ids come back absent
            more = false;
            for (long id : candidates) {
                if (out.size() == limit) { more = true; break; }             // a candidate exists beyond this page
                Post p = byId.get(id);
                if (p != null) out.add(p);
                cur = id;
            }
            if (more) break;
            if (candidates.size() <= limit) break;                           // fewer than asked for: nothing left below
            more = true;                                                     // a full batch: there may be more; the next round decides
            if (out.size() == limit) break;
        }
        Long next = !more ? null : out.size() == limit ? out.get(out.size() - 1).id() : cur;      // short page: everything examined was deleted
        return new Page(out, next);
    }

    /** Rebuilds the pushed timeline from the database: recent posts of every followee that is not a celebrity (celebrities are pulled anyway). */
    void rebuild(String user, List<Followee> followees) {
        List<String> authors = followees.stream().filter(f -> !isCelebrity(f.followerCount())).map(Followee::id).toList();
        List<Long> ids = store.recentPostsByAuthors(authors, null, props.timelineSize()).stream().map(Post::id).toList();
        cache.build(user, ids);
    }

    public Page profile(String author, Long cursor, int limit) {
        if (limit < 1 || limit > 100) throw new ApiException(400, "INVALID_LIMIT", "limit is 1..100");
        List<Post> posts = store.recentPostsByAuthors(List.of(author), cursor, limit + 1);
        boolean more = posts.size() > limit;
        List<Post> page = more ? posts.subList(0, limit) : posts;
        return new Page(page, more ? page.get(page.size() - 1).id() : null);
    }
}
