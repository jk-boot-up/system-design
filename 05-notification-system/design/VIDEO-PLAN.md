# Video plan

How the notification system is taught on video. The video rules are the same for every system in this repository, and follow the security repository's video standard: videokit, Piper `en_US-amy-medium` at speed 0.8, −16 LUFS, 1920×1080 layout encoded at 3840×2160, real values on screen, acronyms spelled out, third-person credit. **Files are prepared, never uploaded**; each video gets an upload sheet in `docs/youtube.md`. Nothing here is rendered yet; scripts come first.

| # | Video (5 to 10 min) | Built from | Real values shown |
|---:|---|---|---|
| 0 | The notification system: one API, a database queue, three channels | [HLD](01-high-level-design.md), [11 diagrams](11-system-module-service-diagrams.md) | port 19580 |
| 1 | The PostgreSQL queue: SKIP LOCKED and leases | [ADR 0001](adr/0001-postgres-outbox-queue.md) | 6 dispatchers, no double send |
| 2 | Idempotency keys | [ADR 0002](adr/0002-idempotency-key.md) | the same request sent twice, one delivery |
| 3 | At-least-once, retries, backoff with jitter, dead letters | [ADR 0003](adr/0003-at-least-once.md), [ADR 0004](adr/0004-backoff-and-dead-letter.md) | attempt delays, a dead notification retried |
| 4 | Preferences, quiet hours and templates | [04 data](04-database-design.md), [SPEC](SPEC.md) | a quiet-hours window across a clock change |
| 5 | Providers, failover and what is simulated | [ADR 0005](adr/0005-simulated-providers.md), [15 runbooks](15-runbooks.md) | failover provider, logging providers |

**Scripts:** written in [video-scripts](video-scripts/README.md) and checked against the code.

**Order of work:** scripts written and checked against the code and tests, then video 0 rendered and reviewed with the author, then the rest, then one upload sheet each. The long course video is assembled last from the final parts.

**Done when:** every script is checked against the code, every video renders with `.mp4`, `.srt`, thumbnail and sheet, and nothing is uploaded.
