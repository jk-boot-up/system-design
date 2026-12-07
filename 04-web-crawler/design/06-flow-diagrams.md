# 06 Flow diagrams
**Should this URL be fetched?**
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--flow-diagrams.dark.svg">
  <img alt="Flow diagrams diagram" src="diagrams/flow-diagrams--flow-diagrams.light.svg">
</picture>
**robots.txt (RFC 9309)**: the longest matching `Allow`/`Disallow` rule wins, `Allow` wins ties; `*` and `$` wildcards; the group for the crawler's agent token, else `*`; `Crawl-delay` raises the per-host delay. **Duplicate content**: same SHA-256 as an earlier page → record `duplicateOf`, do not extract its links.
**Politeness**: a host is *leased* from `next()` to `done()`: one request at a time per host; `done()` schedules `readyAt = now + max(default delay, Crawl-delay)`; the min-heap by `readyAt` means a slow host never blocks the others.
