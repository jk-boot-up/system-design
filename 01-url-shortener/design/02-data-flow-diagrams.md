# 02 Data flow diagrams
**Create.** The only write path for links; the id never leaves the instance's memory block until it is scrambled.
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--data-flow-diagrams.dark.svg">
  <img alt="Data flow diagrams diagram" src="diagrams/data-flow-diagrams--data-flow-diagrams.light.svg">
</picture>
**Redirect.** Read path; touches no write-side service.
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--data-flow-diagrams-2.dark.svg">
  <img alt="Data flow diagrams diagram" src="diagrams/data-flow-diagrams--data-flow-diagrams-2.light.svg">
</picture>
**Clicks.**
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--data-flow-diagrams-3.dark.svg">
  <img alt="Data flow diagrams diagram" src="diagrams/data-flow-diagrams--data-flow-diagrams-3.light.svg">
</picture>
| Data | Written by | Read by | Lifetime |
|---|---|---|---|
| `links` | url-service | url-service, redirect-service (read-only role) | until deleted; 5-year retention target |
| `link:{key}`, `neg:{key}`, `tomb:{key}` | redirect-service (fill), url-service (invalidate on delete) | redirect-service | 1 h with jitter / 60 s / 1 h |
| click event `{key, ts, client}` (client is browser, bot or other; no country, no IP address) | redirect-service | click-analytics | Kafka retention; lossy by design (ADR 0005) |
| `clicks_daily(key, day, clicks)` | click-analytics | stats API | long-lived aggregate |
