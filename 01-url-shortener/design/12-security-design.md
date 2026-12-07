# 12 Security design
| Threat | Control | Residual risk |
|---|---|---|
| Guessing or enumerating keys | scrambled, non-sequential ids; random-looking 7-char keys; negative cache stops random scans reaching the database | 3.5 T key space, so scanning is costly but not impossible; edge rate limit |
| Open redirect to internal targets (SSRF-style) | only http/https, no credentials; loopback, private, link-local and own-domain hosts refused at create | DNS rebinding after creation (re-check at redirect is an open item) |
| Malware / phishing links | a host deny-list and a report endpoint are planned (SPEC N5), not built | none yet: links to bad sites are accepted |
| Unauthorised delete | delete token returned once, stored only as a hash, compared in constant time | lost token cannot be recovered |
| Creation floods | per-client token bucket at the edge (project 02 is the limiter) | distributed botnets |
| Injection | parameterised SQL only; strict key and alias patterns | none known |
| Cache poisoning / resurrecting deleted links | tombstones; only url-service writes invalidations; redirect-service has a read-only database role | Redis compromise |
| Data exposure | no personal data in links; clicks keep a coarse client class (browser, bot, other) only: no IP address, no country | targets themselves may contain secrets in query strings: documented |
TLS terminates at the edge; errors are RFC 9457; pods run non-root with a read-only file system; secrets come from the platform.
