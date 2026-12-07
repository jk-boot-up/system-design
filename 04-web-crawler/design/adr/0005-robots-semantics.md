# 0005 robots.txt semantics
**Accepted.** RFC 9309: most specific user-agent group, else `*`; longest matching rule wins, Allow wins ties; `*` and `$`; 4xx = unrestricted, 5xx/unreachable = disallowed. `Crawl-delay` (non-standard but common) raises the per-host delay. Robots rules are cached one hour (one minute after a failure).
