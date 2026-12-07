# 12 Security design
| Threat | Control | Residual risk |
|---|---|---|
| SSRF: a page links to `http://169.254.169.254/`, `localhost`, `10.x`, or redirects there | `UrlGuard` resolves each hop's host and refuses loopback, private (RFC 1918), link-local, any-local, unique-local and metadata addresses; redirects followed by hand so every hop is checked; egress NetworkPolicy as the second wall (ADR 0003) | DNS rebinding between the check and the connection: connect to the checked address (open item: pin the resolved IP) |
| Crawler used as a DoS tool | per-host single-flight, ≥ 1 s delay, `Crawl-delay`, per-host queue cap, page and depth limits | many hosts sharing one IP are each polite but jointly heavy |
| Crawler traps (calendars, session ids) | depth and page limits, per-host cap, tracking parameters stripped, duplicate-content detection | clever traps within limits cost the limit |
| Resource exhaustion by huge or slow pages | 1 MiB cap, 10 s timeout, HTML only | – |
| Malicious content | pages are parsed, never executed (no JavaScript, no rendering); bodies are not stored | parser bugs: keep jsoup current |
| Unauthorised use of the API | currently none beyond network placement and `max-concurrent-crawls`; put it behind the platform's auth (open) | anyone who can reach it can start crawls |
| Identification and abuse reports | User-Agent with a contact URL; obeys robots.txt | – |
