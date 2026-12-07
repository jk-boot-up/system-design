# Video scripts


| # | Script |
|---:|---|
| 0 | [The crawler: frontier, politeness and the crawl loop](00-overview.md) |
| 1 | [The frontier: per-host queues and a ready-time heap](01-frontier.md) |
| 2 | [The Bloom filter and URL normalisation](02-bloom-and-normalisation.md) |
| 3 | [robots.txt semantics](03-robots.md) |
| 4 | [Safety: SSRF defence and fetch limits](04-safety.md) |
| 5 | [From one process to many](05-distribution.md) |

## Rules for every script

- **Pipeline:** videokit narration with Piper `en_US-amy-medium` at speed 0.8, −16 LUFS; slides laid out at 1920×1080 and encoded at 3840×2160. Files are prepared, never uploaded.
- **Scenes:** each has *On screen* (what is shown, with real values) and *Narration* (what is said). A step shows its input and its result in separate labelled boxes, input first.
- **Narration:** third-person credit in the opening ("This video is presented by Jayasekhar Konduru"); acronyms spoken letter by letter ("U R L", "H T T P"); numbers written as words; short sentences; `[pause]` marks a pause; "ID" is spoken "I D"; the closing never names another video.
- **Length:** about 130 spoken words a minute at speed 0.8, so 650 words is about 5 minutes.
- **Accuracy:** every number and name was taken from the code, the tests or the configuration, not from the design text alone; what was checked is listed in each script's header.

Checked against `crawler-service` (`core/Frontier`, `BloomFilter`, `UrlNormalizer`, `RobotsRules`, `fetch/UrlGuard`, `Fetcher`, `application.yml`), the ADRs,
[09 API](../09-api-catalogue.md), [14](../14-capacity-and-performance.md) and `tests/e2e/smoke.sh`. Worked numbers are computed from the code's formulas.
Said plainly: one process, in-memory state, no throughput measured; the compose demo turns the SSRF guard off to reach a private test site.
Code note found while checking: a comment in `UrlGuard` points to ADR 0005 for the SSRF design; the ADR is 0003 (comment only; left for a code change).
