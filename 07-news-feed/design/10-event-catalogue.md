# 10 Event and message catalogue
No broker in this version; fan-out is an in-process asynchronous task. The internal events and what a durable version would publish:
| Event | Today | Shape | Consumers |
|---|---|---|---|
| `PostCreated {postId, authorId, createdAt}` | in-process call to the fan-out task after the insert commits | – | fan-out (push to built timelines) |
| `PostDeleted {postId}` | none needed: hydration skips deleted posts | – | – |
| `Followed {follower, followee}` / `Unfollowed` | in-process: backfill/cleanup of the follower's timeline | – | timeline cache |
| Redis ZSET `feed:{user}` | score = post time in ms, member = 19-digit zero-padded id | ≤ 800 | feed reads |
| Redis marker `feed:built:{user}` | exists once a timeline was built | TTL 30 d | fan-out and read decide on it |
**To make fan-out crash-safe** (open): publish `PostCreated` to a partitioned log keyed by author in the same transaction as the insert (outbox, as in project 05); fan-out workers consume and push; at-least-once is fine because `ZADD` of the same id is idempotent. Likes, comments and notifications would be further consumers of the same stream (a notification to project 05).
