# Video scripts

Scripts for the videos in the [video plan](../VIDEO-PLAN.md). Written first, checked against the code, rendered later.

| # | Script |
|---:|---|
| 0 | [The news feed: posts, follows, timelines](00-overview.md) |
| 1 | [Fan-out on write, on read, and the hybrid](01-hybrid-fanout.md) |
| 2 | [Redis as a rebuildable cache](02-redis-cache.md) |
| 3 | [Snowflake ids and cursor pagination](03-snowflake-and-cursors.md) |
| 4 | [Follow, unfollow and delete](04-follow-and-delete.md) |
| 5 | [Ranking: why it is chronological first](05-ranking.md) |

## Rules for every script

- **Pipeline:** videokit narration with Piper `en_US-amy-medium` at speed 0.8, −16 LUFS; slides laid out at 1920×1080 and encoded at 3840×2160. Files are prepared, never uploaded.
- **Scenes:** each has *On screen* (what is shown, with real values) and *Narration* (what is said). A step shows its input and its result in separate labelled boxes, input first.
- **Narration:** third-person credit in the opening ("This video is presented by Jayasekhar Konduru"); acronyms spoken letter by letter ("U R L", "H T T P"); numbers written as words; short sentences; `[pause]` marks a pause; "ID" is spoken "I D"; the closing never names another video.
- **Length:** about 130 spoken words a minute at speed 0.8, so 650 words is about 5 minutes.
- **Accuracy:** every number and name was taken from the code, the tests or the configuration, not from the design text alone; what was checked is listed in each script's header.

Checked against `feed-service` (`core/SnowflakeId`, `Merge`, `service/FeedService`, `cache/TimelineCache`, `store/FeedStore`, `application.yml`), the ADRs and [09 API](../09-api-catalogue.md).
The Snowflake worked example is computed from the code's bit layout. Said plainly: fan-out is in-process and best effort; no ranking; nothing load tested
(measured: 25 posts paged in three pages with no gap, 160,000 ids from 8 threads without a collision, the feed identical after a Redis flush).
