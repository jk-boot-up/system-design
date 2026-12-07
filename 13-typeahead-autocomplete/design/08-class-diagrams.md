# 08 Class diagrams
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/class-diagrams--class-diagrams.dark.svg">
  <img alt="Class diagrams diagram" src="diagrams/class-diagrams--class-diagrams.light.svg">
</picture>
`Trie` and `QueryText` are pure (5 unit tests: results equal a brute-force scan, mid-edge prefixes, tie-breaks, normalisation); 8 integration tests cover learning, decay, blocking, caching headers, 304, rate limits, and a failed rebuild keeping the old trie.
