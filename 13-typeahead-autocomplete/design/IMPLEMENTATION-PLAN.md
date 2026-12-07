# Implementation plan
| # | Item | Done when | Status |
|---|---|---|---|
| I1 | Trie | every prefix of 3 random corpora, k = 1, 3, 10 equals brute force | ✅ |
| I2 | Normalisation | tests for case, width, whitespace, control chars, trailing space | ✅ |
| I3 | Ingest and decay | 3200 concurrent records, none lost; old hit fades, new trend overtakes | ✅ |
| I4 | Snapshots and API | ETag/304, cache headers, validation | ✅ |
| I5 | Abuse and blocklist | repeat counts once, 31st search throttled, blocked word removed | ✅ |
| I6 | Compose with edge, k8s, CI, smoke | smoke passes | ✅ (CI not run here) |
| I7 | Personalisation, typo tolerance, sharded trie | | ⏳ |
