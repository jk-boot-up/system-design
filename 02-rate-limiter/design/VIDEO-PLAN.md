# Video plan

How the rate limiter is taught on video. Same rules as the [e-commerce plan](../../e-commerce/design/VIDEO-PLAN.md) sections 4 to 6 and the security repository's video standard: videokit, Piper `en_US-amy-medium` at speed 0.8, −16 LUFS, 1920×1080 layout encoded at 3840×2160, real values on screen, acronyms spelled out, third-person credit. **Files are prepared, never uploaded**; each video gets an upload sheet in `docs/youtube.md`. Nothing here is rendered yet; scripts come first.

| # | Video (5 to 10 min) | Built from | Real values shown |
|---:|---|---|---|
| 0 | The rate limiter: where it sits and what a decision costs | [HLD](01-high-level-design.md), [11 diagrams](11-system-module-service-diagrams.md) | gateway to service to Redis, port 19180 |
| 1 | Token bucket against sliding window | [ADR 0001](adr/0001-algorithms.md), [SPEC](SPEC.md) | a burst of 10 requests under each algorithm |
| 2 | Atomic Lua scripts and one clock | [ADR 0002](adr/0002-redis-lua-and-time.md) | 200 parallel callers, exact counts |
| 3 | Where to put the limiter | [ADR 0003](adr/0003-placement.md) | the three options in the HLD table |
| 4 | When Redis fails: fail-open, fail-closed, local fallback | [ADR 0004](adr/0004-failure-policy.md), [15 runbooks](15-runbooks.md) | breaker states, per-rule policy |
| 5 | Headers, observability and load | [09 API](09-api-catalogue.md), [13](13-observability-and-slos.md), [14](14-capacity-and-performance.md) | RateLimit headers, 429, p99 |

**Scripts:** written in [video-scripts](video-scripts/README.md) and checked against the code.

**Order of work:** scripts written and checked against the code and tests, then video 0 rendered and reviewed with the author, then the rest, then one upload sheet each. The long course video is assembled last from the final parts, as in the e-commerce plan.

**Done when:** every script is checked against the code, every video renders with `.mp4`, `.srt`, thumbnail and sheet, and nothing is uploaded.
