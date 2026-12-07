# Video scripts


| # | Script |
|---:|---|
| 0 | [The notification system: one API, a database queue, three channels](00-overview.md) |
| 1 | [The PostgreSQL queue: SKIP LOCKED and leases](01-queue.md) |
| 2 | [Idempotency keys](02-idempotency.md) |
| 3 | [At-least-once, retries, backoff with jitter, dead letters](03-retries.md) |
| 4 | [Preferences, quiet hours and templates](04-preferences-and-templates.md) |
| 5 | [Providers, failover and what is simulated](05-providers.md) |

## Rules for every script

- **Pipeline:** videokit narration with Piper `en_US-amy-medium` at speed 0.8, −16 LUFS; slides laid out at 1920×1080 and encoded at 3840×2160. Files are prepared, never uploaded.
- **Scenes:** each has *On screen* (what is shown, with real values) and *Narration* (what is said). A step shows its input and its result in separate labelled boxes, input first.
- **Narration:** third-person credit in the opening ("This video is presented by Jayasekhar Konduru"); acronyms spoken letter by letter ("U R L", "H T T P"); numbers written as words; short sentences; `[pause]` marks a pause; "ID" is spoken "I D"; the closing never names another video.
- **Length:** about 130 spoken words a minute at speed 0.8, so 650 words is about 5 minutes.
- **Accuracy:** every number and name was taken from the code, the tests or the configuration, not from the design text alone; what was checked is listed in each script's header.

Checked against `notification-service` (`api/NotificationService`, `delivery/Dispatcher`, `Store.claim`, `core/Backoff`, `QuietHours`, `TemplateRenderer`, `application.yml`),
the ADRs and [09 API](../09-api-catalogue.md). Worked backoff numbers are computed from the code's formula. Said plainly: providers only log; no throughput was measured
(the one concurrency measurement is six dispatchers, ten rounds, 150 deliveries, zero double sends).
