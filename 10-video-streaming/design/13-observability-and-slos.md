# 13 Observability and SLOs
| SLI | Objective |
|---|---|
| playback availability (2xx of requests for READY videos) | 99.9 % |
| master playlist p99 at the edge / origin | < 100 ms / < 300 ms |
| upload-to-READY for a 10-minute 1080p video (p95) | < 3× real time with a worker per video; queue wait < 5 min |
| videos FAILED for transient reasons | < 1 % |
| origin requests per uncached segment burst | 1 (cache lock) |
**Signals now:** `http_server_requests_seconds`, JVM, Hikari, nginx edge logs (cache status). **Not yet exported (first additions):** queue depth and age, encode seconds per input second, attempts and failures by reason, workers busy, edge hit ratio.
| Alert | Condition | Severity |
|---|---|---|
| QueueAge | oldest QUEUED > 15 min | page (workers dead or too few) |
| FailedRate | FAILED share > 5 % for 30 min | ticket |
| StuckProcessing | PROCESSING with an expired lease for > 45 min | ticket |
| OriginErrors | 5xx > 1 % | page |
| LowHitRatio | edge hit ratio < 90 % for segments | ticket |
