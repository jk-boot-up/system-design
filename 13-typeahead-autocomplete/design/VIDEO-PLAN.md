# Video plan

How typeahead autocomplete is taught on video. The video rules are the same for every system in this repository, and follow the security repository's video standard: videokit, Piper `en_US-amy-medium` at speed 0.8, −16 LUFS, 1920×1080 layout encoded at 3840×2160, real values on screen, acronyms spelled out, third-person credit. **Files are prepared, never uploaded**; each video gets an upload sheet in `docs/youtube.md`. Nothing here is rendered yet; scripts come first.

| # | Video (5 to 10 min) | Built from | Real values shown |
|---:|---|---|---|
| 0 | Typeahead: the read path, the write path, the edge | [HLD](01-high-level-design.md), [11 diagrams](11-system-module-service-diagrams.md) | suggest nodes 20381 and 20382, edge 20380 |
| 1 | A trie with top-k at every node | [ADR 0001](adr/0001-trie-with-topk-at-nodes.md) | every prefix equals brute force |
| 2 | Counting searches with decay | [ADR 0002](adr/0002-decayed-counter.md), [ADR 0005](adr/0005-batch-counting-and-abuse.md) | a trend overtaking an old favourite |
| 3 | Immutable snapshots and atomic swap | [ADR 0004](adr/0004-immutable-snapshots.md) | rebuild every 30 s, same ETag on both nodes |
| 4 | Caching at the edge: max-age, stale-while-revalidate, 304 | [ADR 0003](adr/0003-cache-at-the-edge-not-in-the-node.md) | MISS then HIT, then 304 |
| 5 | Safety: minimum score and the blocklist | [ADR 0006](adr/0006-min-score-and-blocklist.md), [12 security](12-security-design.md) | a blocked word never suggested |

**Scripts:** written in [video-scripts](video-scripts/README.md) and checked against the code.

**Order of work:** scripts written and checked against the code and tests, then video 0 rendered and reviewed with the author, then the rest, then one upload sheet each. The long course video is assembled last from the final parts.

**Done when:** every script is checked against the code, every video renders with `.mp4`, `.srt`, thumbnail and sheet, and nothing is uploaded.
