# 02 Data flow diagrams
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--data-flow-diagrams.dark.svg">
  <img alt="Data flow diagrams diagram" src="diagrams/data-flow-diagrams--data-flow-diagrams.light.svg">
</picture>
| Data | Where | Lifetime |
|---|---|---|
| Frontier: per-host FIFO queues + min-heap of (host, readyAt) | memory | the crawl; **lost on restart** (ADR 0004) |
| Bloom filter of normalised URLs | memory (≈ 9.6 bits per URL at 1 % false positives) | the crawl |
| Robots rules per origin | memory | 1 h (or 1 min after a 5xx) |
| Page records `{url, depth, status, title, links, contentHash, duplicateOf}` | memory, paged by the API | until the process ends |
| Page bodies | **never stored** | – |
