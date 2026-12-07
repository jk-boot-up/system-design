# 04 Data design
PostgreSQL: `users(id, follower_count, following_count)` · `follows(follower, followee) PK` + index `(followee, follower)` for fan-out paging · `posts(id bigint Snowflake PK, author, body, created_at, deleted)` + index `(author, id DESC)`.
Redis: `feed:{user}` ZSET (score = ms, member = 19-digit id, ≤ 800, TTL 30 d) · `feed:built:{user}` marker (TTL 30 d).
Counters are maintained in the follow/unfollow transaction; the threshold decision reads `follower_count`.
Scale-out: shard `posts` by author hash (queries are by author or id), `follows` by follower.
