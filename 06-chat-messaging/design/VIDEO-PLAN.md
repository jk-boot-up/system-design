# Video plan

How chat messaging is taught on video. The video rules are the same for every system in this repository, and follow the security repository's video standard: videokit, Piper `en_US-amy-medium` at speed 0.8, −16 LUFS, 1920×1080 layout encoded at 3840×2160, real values on screen, acronyms spelled out, third-person credit. **Files are prepared, never uploaded**; each video gets an upload sheet in `docs/youtube.md`. Nothing here is rendered yet; scripts come first.

| # | Video (5 to 10 min) | Built from | Real values shown |
|---:|---|---|---|
| 0 | Chat: nodes, WebSockets, PostgreSQL and Redis | [HLD](01-high-level-design.md), [11 diagrams](11-system-module-service-diagrams.md) | chat-1 19681, chat-2 19682 |
| 1 | Ordering messages: a per-conversation sequence | [ADR 0001](adr/0001-row-lock-sequence.md) | 40 concurrent sends, no gaps |
| 2 | Fan-out across nodes with Redis | [ADR 0002](adr/0002-redis-fanout-best-effort.md), [ADR 0004](adr/0004-fanout-on-write.md) | A on one node, B on the other |
| 3 | Presence with expiring keys | [ADR 0003](adr/0003-presence-ttl.md) | a heartbeat, then silence |
| 4 | Reconnecting, read cursors and receipts | [09 API and protocol](09-api-catalogue.md) | offline catch-up by sequence |
| 5 | Protecting the node: tokens, frame limits, slow consumers | [ADR 0005](adr/0005-tokens-in-query-string.md), [ADR 0006](adr/0006-disconnect-slow-consumers.md), [12 security](12-security-design.md) | a flood, a slow reader cut off |

**Scripts:** written in [video-scripts](video-scripts/README.md) and checked against the code.

**Order of work:** scripts written and checked against the code and tests, then video 0 rendered and reviewed with the author, then the rest, then one upload sheet each. The long course video is assembled last from the final parts.

**Done when:** every script is checked against the code, every video renders with `.mp4`, `.srt`, thumbnail and sheet, and nothing is uploaded.
