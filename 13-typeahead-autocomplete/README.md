# Typeahead / search autocomplete

Suggestions while typing: a prefix in, the ten most popular completions out, fast enough to run on every keystroke. A compressed trie with the
best completions precomputed at every node answers in time proportional to the prefix length. Popularity is a decayed counter fed by completed
searches; every layer caches (browser, edge, ETag revalidation); abuse and offensive queries are handled before they reach anyone's suggestions.
Java 25, Spring Boot 4.2, PostgreSQL 19, nginx as the edge.

| Read | |
|---|---|
| [Status](STATUS.md) · [Prerequisites](PREREQUISITES.md) | Done/open, tools |
| [Specification](design/SPEC.md) · [Design documents](design/README.md) | Requirements, structures, flows, ADRs |

```
13-typeahead-autocomplete/
├─ design/
├─ services/typeahead-service/   trie, ingest (counting, flush), snapshot swap, suggest API
├─ deploy/compose                PostgreSQL, two nodes, nginx edge cache (project "typeahead")
├─ deploy/k8s                    Deployment, HPA, PDB, network policy, overlays
└─ tests/e2e/smoke.sh            13 users search, both nodes agree, edge MISS then HIT, 304, blocklist
```
Ports 20300–20399: PostgreSQL 20332, edge 20380, nodes 20381 and 20382.
