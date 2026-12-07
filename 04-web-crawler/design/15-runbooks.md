# 15 Runbooks
**A site owner complains**: find the host in the page records, stop the crawl (`DELETE /crawls/{id}`), add the host to the exclusion list (configuration; open) and reply using the contact URL in the User-Agent. Check the access logs: one request at a time and ≥ the delay is the guarantee.
**Crawl stuck RUNNING**: `queued` > 0 but no progress → the hosts left are cooling (long `Crawl-delay`) or the frontier is leased by workers waiting on slow hosts (10 s timeout). Look at `skipped.failed`; wait for the timeout; stop if it is a trap.
**Out of memory**: lower `max-pages-limit` / `max-concurrent-crawls`, or stop the largest crawl; remember the state is lost on restart (ADR 0004).
**Many `blocked`**: a source is submitting private or metadata URLs, or a site redirects inward. Confirm the NetworkPolicy still denies cluster ranges.
**`failed` high for one host**: it is down or rate limiting us; the per-host delay already protects it; stop the crawl or lengthen `politeness-delay`.
**Restart**: all running crawls are lost; re-submit the seeds.
