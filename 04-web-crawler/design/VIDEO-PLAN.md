# Video plan

How the web crawler is taught on video. The video rules are the same for every system in this repository, and follow the security repository's video standard: videokit, Piper `en_US-amy-medium` at speed 0.8, −16 LUFS, 1920×1080 layout encoded at 3840×2160, real values on screen, acronyms spelled out, third-person credit. **Files are prepared, never uploaded**; each video gets an upload sheet in `docs/youtube.md`. Nothing here is rendered yet; scripts come first.

| # | Video (5 to 10 min) | Built from | Real values shown |
|---:|---|---|---|
| 0 | The crawler: frontier, politeness and the crawl loop | [HLD](01-high-level-design.md), [11 diagrams](11-system-module-service-diagrams.md) | port 19481, the 30-page test site on 19480 |
| 1 | The frontier: per-host queues and a ready-time heap | [ADR 0001](adr/0001-frontier-per-host-queues.md) | one host's delay, two hosts interleaved |
| 2 | The Bloom filter and URL normalisation | [ADR 0002](adr/0002-bloom-filter.md) | 1.2 bytes per URL, false-positive rate |
| 3 | robots.txt semantics | [ADR 0005](adr/0005-robots-semantics.md) | `/p13.html` excluded |
| 4 | Safety: SSRF defence and fetch limits | [ADR 0003](adr/0003-ssrf-defence.md), [12 security](12-security-design.md) | a redirect to a private address refused |
| 5 | From one process to many | [ADR 0004](adr/0004-single-process-first.md) | partition by host hash |

**Scripts:** written in [video-scripts](video-scripts/README.md) and checked against the code.

**Order of work:** scripts written and checked against the code and tests, then video 0 rendered and reviewed with the author, then the rest, then one upload sheet each. The long course video is assembled last from the final parts.

**Done when:** every script is checked against the code, every video renders with `.mp4`, `.srt`, thumbnail and sheet, and nothing is uploaded.
