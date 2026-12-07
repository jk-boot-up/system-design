# Video scripts

Scripts for the videos in the [video plan](../VIDEO-PLAN.md). Format and narration rules: see the
[URL shortener scripts](../../../01-url-shortener/design/video-scripts/README.md) (same rules, repeated here only where they matter: third-person credit
in the opening, acronyms spoken letter by letter, numbers as words, closing never names another video).

| # | Script |
|---:|---|
| 0 | [The rate limiter: where it sits and what a decision costs](00-overview.md) |
| 1 | [Token bucket against sliding window](01-algorithms.md) |
| 2 | [Atomic Lua scripts and one clock](02-lua-and-time.md) |
| 3 | [Where to put the limiter](03-placement.md) |
| 4 | [When Redis fails](04-failure-policy.md) |
| 5 | [Headers, observability and load](05-headers-and-load.md) |

Checked against the code (`services/ratelimit-service`: `algo`, `decision`, `rules`, `lua/*.lua`, `application.yml`), the ADRs,
[09 API](../09-api-catalogue.md) and [14 capacity](../14-capacity-and-performance.md). Worked numbers in the scripts are computed from the
Lua formulas. Said plainly in the scripts: the 200 thousand decisions a second target was not measured; the laptop run is a regression guard.
