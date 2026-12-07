# Video plan

How the URL shortener is taught on video. Same rules as the [e-commerce plan](../../e-commerce/design/VIDEO-PLAN.md) sections 4 to 6 and the security repository's video standard: videokit, Piper `en_US-amy-medium` at speed 0.8, −16 LUFS, 1920×1080 layout encoded at 3840×2160, real values on screen, acronyms spelled out, third-person credit. **Files are prepared, never uploaded**; each video gets an upload sheet in `docs/youtube.md`. Nothing here is rendered yet; scripts come first.

| # | Video (5 to 10 min) | Built from | Real values shown |
|---:|---|---|---|
| 0 | The URL shortener: architecture and the three request paths | [HLD](01-high-level-design.md), [11 diagrams](11-system-module-service-diagrams.md) | ports 19080 to 19082, topic `url-shortener.clicks` |
| 1 | Requirements and capacity: 20 000 redirects per second | [SPEC](SPEC.md), [14 capacity](14-capacity-and-performance.md) | read:write ratio, cache sizing |
| 2 | Making short keys: id blocks, scrambling, Base62 | [ADR 0002](adr/0002-key-allocation.md) | a leased block of 10 000 ids, one id to key |
| 3 | The redirect path: three cache levels, 301 against 302, 404 and 410 | [ADR 0003](adr/0003-read-write-split.md), [flows](06-flow-diagrams.md) | cache TTLs, the 5 s staleness window |
| 4 | Clicks without slowing redirects | [ADR 0005](adr/0005-click-events-async.md), [ADR 0007](adr/0007-click-aggregates-in-postgresql.md) | bounded queue, batch fold, `clicks_daily` |
| 5 | Sharding and growth | [ADR 0004](adr/0004-sharding-by-key.md), [04 database](04-database-design.md) | shard by key, replica role |
| 6 | Security, observability and runbooks | [12](12-security-design.md), [13](13-observability-and-slos.md), [15](15-runbooks.md) | private-address check, SLO numbers |

**Scripts:** written in [video-scripts](video-scripts/README.md) and checked against the code.

**Order of work:** scripts written and checked against the code and tests, then video 0 rendered and reviewed with the author, then the rest, then one upload sheet each. The long course video is assembled last from the final parts, as in the e-commerce plan.

**Done when:** every script is checked against the code, every video renders with `.mp4`, `.srt`, thumbnail and sheet, and nothing is uploaded.
