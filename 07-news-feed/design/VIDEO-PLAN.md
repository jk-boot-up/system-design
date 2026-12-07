# Video plan

How the news feed is taught on video. The video rules are the same for every system in this repository, and follow the security repository's video standard: videokit, Piper `en_US-amy-medium` at speed 0.8, −16 LUFS, 1920×1080 layout encoded at 3840×2160, real values on screen, acronyms spelled out, third-person credit. **Files are prepared, never uploaded**; each video gets an upload sheet in `docs/youtube.md`. Nothing here is rendered yet; scripts come first.

| # | Video (5 to 10 min) | Built from | Real values shown |
|---:|---|---|---|
| 0 | The news feed: posts, follows, timelines | [HLD](01-high-level-design.md), [11 diagrams](11-system-module-service-diagrams.md) | feed-1 19781, feed-2 19782 |
| 1 | Fan-out on write, on read, and the hybrid | [ADR 0001](adr/0001-hybrid-fanout.md) | a celebrity above the follower threshold |
| 2 | Redis as a rebuildable cache | [ADR 0002](adr/0002-redis-is-a-cache.md), [ADR 0004](adr/0004-skip-inactive-users.md) | Redis flushed, timeline rebuilt |
| 3 | Snowflake ids and cursor pagination | [ADR 0003](adr/0003-snowflake-ids.md) | one id split into time, node, sequence |
| 4 | Follow, unfollow and delete | [05 sequence](05-sequence-diagrams.md) | backfill and cleanup |
| 5 | Ranking: why it is chronological first | [ADR 0005](adr/0005-chronological-first.md), [14 capacity](14-capacity-and-performance.md) | what a ranker would add |

**Scripts:** written in [video-scripts](video-scripts/README.md) and checked against the code.

**Order of work:** scripts written and checked against the code and tests, then video 0 rendered and reviewed with the author, then the rest, then one upload sheet each. The long course video is assembled last from the final parts.

**Done when:** every script is checked against the code, every video renders with `.mp4`, `.srt`, thumbnail and sheet, and nothing is uploaded.
