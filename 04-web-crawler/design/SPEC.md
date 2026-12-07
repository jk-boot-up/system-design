# Web crawler: specification
| | |
|---|---|
| Status | Draft 1 |
| Scope | Crawl a bounded part of the web politely and report what was found |
| Stack | Java 25, Spring Boot 4.2, jsoup |

## 1. Problem
Starting from seed URLs, fetch pages, extract links, and repeat, without hammering any site, without fetching the same page twice, without
being tricked into fetching internal resources, and without running forever on infinite sites.

## 2. Requirements
| ID | Requirement |
|---|---|
| F1 | Start a crawl from 1–100 seeds with a page limit and depth limit; query progress; stop it. |
| F2 | Breadth first. Each page is fetched at most once per crawl (URL normalisation + Bloom filter); identical content under another URL is detected and its links are not followed again. |
| F3 | Obey robots.txt (RFC 9309) including `Allow`, wildcards, `$`, and `Crawl-delay`; identify with a User-Agent. |
| F4 | Politeness: never more than one request at a time to a host, and at least the delay (default 1 s, or the host's Crawl-delay) between requests. |
| F5 | Only HTML, only http(s), at most 1 MiB per page, at most 5 redirects. |
| N1 | Safety: refuse loopback, private, link-local and metadata addresses, on every redirect hop (SSRF). |
| N2 | Robustness: crawler traps are bounded by the depth limit, the page limit, and a per-host queue cap. |
| N3 | A slow or dead host must not stall others. |

## 3. Capacity (design target for a distributed version; the shipped service is one process)
1 billion pages/month ≈ 385 pages/s. At 100 KB average that is 38 MB/s ≈ 100 TB/month raw. Bloom filter for 1 B URLs at 1 % false
positives: 9.6 bits each ≈ 1.2 GB. With a 1 s per-host delay one crawler thread can serve at most 1 request/s *per host*, so throughput
comes from many hosts in parallel: 385 pages/s needs ≥ 385 hosts in flight, hence ~400 concurrent fetches (virtual threads make this cheap).
Measured here: functional only; throughput is bounded by politeness, not CPU (see 14).

## 4. Architecture
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/spec--architecture.dark.svg">
  <img alt="Architecture diagram" src="diagrams/spec--architecture.light.svg">
</picture>
**Frontier.** One FIFO per host (breadth first within a host) plus a min-heap of hosts ordered by the instant they may next be contacted.
`next()` pops the heap if the head is ready; the host is *leased* until `done()` so only one request per host is in flight; `done()` sets
`readyAt = now + max(default delay, Crawl-delay)`. O(log hosts), no scanning, fair across hosts.
**Dedup.** URLs are normalised (lower-case host, default ports, fragments, dot segments, sorted query, tracking parameters removed, IDN →
punycode), then tested against a Bloom filter (no false negatives; a few pages are wrongly skipped at the false-positive rate). Page content is
SHA-256 hashed; a second URL with the same hash is recorded as a duplicate and its links are not expanded.
**Robots.** Cached per origin for an hour. 2xx: parse; 4xx: no rules; 5xx or unreachable: disallow all and retry in a minute (RFC 9309 §2.3.1).
**Fetcher.** Redirects are followed by hand so each hop is normalised and checked by the SSRF guard; bodies are read with a hard cap.

## 5. Failure modes
| Failure | Behaviour |
|---|---|
| Host slow / down | request timeout (10 s), counted under `failed`; the host's next URL waits its delay; other hosts continue |
| robots.txt 5xx | host treated as disallowed until the next minute |
| Infinite site | stops at depth/page limits; per-host queue cap 5,000 |
| Redirect to `http://169.254.169.254/` | `blocked` |
| Process restart | **crawl state is lost** (ADR 0004) |

## 6. Security
SSRF guard (application) + egress network policy (cluster); no cookies, no credentials, no JavaScript execution; the crawler never
stores page bodies, only url/title/hash/link count; User-Agent identifies the crawler with a contact URL.
