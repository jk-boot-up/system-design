# Video plan

How ride sharing is taught on video. The video rules are the same for every system in this repository, and follow the security repository's video standard: videokit, Piper `en_US-amy-medium` at speed 0.8, −16 LUFS, 1920×1080 layout encoded at 3840×2160, real values on screen, acronyms spelled out, third-person credit. **Files are prepared, never uploaded**; each video gets an upload sheet in `docs/youtube.md`. Nothing here is rendered yet; scripts come first.

| # | Video (5 to 10 min) | Built from | Real values shown |
|---:|---|---|---|
| 0 | Ride sharing: drivers, riders and matching | [HLD](01-high-level-design.md), [11 diagrams](11-system-module-service-diagrams.md) | ride-1 19981, ride-2 19982 |
| 1 | Geohash cells and neighbour search | [ADR 0001](adr/0001-geohash-grid.md) | Oslo and Fiji across the date line |
| 2 | Driver positions in Redis | [ADR 0003](adr/0003-redis-positions-ephemeral.md) | a heartbeat, a stale driver ignored |
| 3 | Matching and offers: greedy nearest, decline and expiry | [ADR 0004](adr/0004-greedy-matching.md), [07 state](07-state-diagrams.md) | 15 s offer, driver tried list |
| 4 | One driver, one trip: the database enforces it | [ADR 0002](adr/0002-database-enforces-exclusivity.md) | 12 racing riders, 3 drivers |
| 5 | Fares, surge and straight-line estimates | [ADR 0005](adr/0005-straight-line-estimates.md), [14 capacity](14-capacity-and-performance.md) | distance × 1.3 at 30 km/h |

**Scripts:** written in [video-scripts](video-scripts/README.md) and checked against the code.

**Order of work:** scripts written and checked against the code and tests, then video 0 rendered and reviewed with the author, then the rest, then one upload sheet each. The long course video is assembled last from the final parts.

**Done when:** every script is checked against the code, every video renders with `.mp4`, `.srt`, thumbnail and sheet, and nothing is uploaded.
