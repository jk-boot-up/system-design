# 01 High-level design
One service, `crawler-service`. Today: a REST API starts a crawl; a pool of virtual-thread workers pulls from the crawl's frontier.
**Scaling path (not built):** partition URLs by `hash(host) mod P` across crawler instances so a host is always owned by one instance
(politeness stays local and needs no coordination); links to other partitions go through Kafka; the Bloom filter is per partition;
pages go to object storage and metadata to a database; the frontier is a durable queue so a crashed instance resumes.
| Quality | Response |
|---|---|
| Politeness | per-host lease + ready-time heap |
| Efficiency | Bloom filter ≈ 1.2 bytes/URL; virtual threads |
| Safety | SSRF guard + network policy; size/redirect/time caps |
