# 04 Data design
In memory per crawl: `Frontier` (host → deque of `Task{url,host,depth}`, heap of hosts by `readyAt`), `BloomFilter` (sized `pages × 20` URLs at 0.1 %), `contentSeen` (hash → first URL), `pages` list of `PageRecord{url, depth, status, title, links, contentHash, duplicateOf}`.
Planned durable model: `pages(url_hash pk, url, fetched_at, status, content_hash, title)`, `links(from_hash, to_hash)`, frontier as a Kafka topic partitioned by host hash.
