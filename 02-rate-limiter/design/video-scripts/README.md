# Video scripts

Scripts for the videos in the [video plan](../VIDEO-PLAN.md). Written first, checked against the code, rendered later.

| # | Script |
|---:|---|
| 0 | [The rate limiter: where it sits and what a decision costs](00-overview.md) |
| 1 | [Token bucket against sliding window](01-algorithms.md) |
| 2 | [Atomic Lua scripts and one clock](02-lua-and-time.md) |
| 3 | [Where to put the limiter](03-placement.md) |
| 4 | [When Redis fails](04-failure-policy.md) |
| 5 | [Headers, observability and load](05-headers-and-load.md) |

## Rules for every script

- **Pipeline:** videokit narration with Piper `en_US-amy-medium` at speed 0.8, −16 LUFS; slides laid out at 1920×1080 and encoded at 3840×2160. Files are prepared, never uploaded.
- **Scenes:** each has *On screen* (what is shown, with real values) and *Narration* (what is said). A step shows its input and its result in separate labelled boxes, input first.
- **Narration:** third-person credit in the opening ("This video is presented by Jayasekhar Konduru"); acronyms spoken letter by letter ("U R L", "H T T P"); numbers written as words; short sentences; `[pause]` marks a pause; "ID" is spoken "I D"; the closing never names another video.
- **Length:** about 130 spoken words a minute at speed 0.8, so 650 words is about 5 minutes.
- **Accuracy:** every number and name was taken from the code, the tests or the configuration, not from the design text alone; what was checked is listed in each script's header.

Checked against the code (`services/ratelimit-service`: `algo`, `decision`, `rules`, `lua/*.lua`, `application.yml`), the ADRs,
[09 API](../09-api-catalogue.md) and [14 capacity](../14-capacity-and-performance.md). Worked numbers in the scripts are computed from the
Lua formulas. Said plainly in the scripts: the 200 thousand decisions a second target was not measured; the laptop run is a regression guard.
