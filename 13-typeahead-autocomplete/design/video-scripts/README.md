# Video scripts

Scripts for the videos in the [video plan](../VIDEO-PLAN.md). Written first, checked against the code, rendered later.

| # | Script |
|---:|---|
| 0 | [Typeahead: the read path, the write path, the edge](00-overview.md) |
| 1 | [A trie with top-k at every node](01-trie.md) |
| 2 | [Counting searches with decay](02-counting-and-decay.md) |
| 3 | [Immutable snapshots and atomic swap](03-snapshots.md) |
| 4 | [Caching at the edge](04-edge-caching.md) |
| 5 | [Safety: minimum score and the blocklist](05-safety.md) |

## Rules for every script

- **Pipeline:** videokit narration with Piper `en_US-amy-medium` at speed 0.8, −16 LUFS; slides laid out at 1920×1080 and encoded at 3840×2160. Files are prepared, never uploaded.
- **Scenes:** each has *On screen* (what is shown, with real values) and *Narration* (what is said). A step shows its input and its result in separate labelled boxes, input first.
- **Narration:** third-person credit in the opening ("This video is presented by Jayasekhar Konduru"); acronyms spoken letter by letter ("U R L", "H T T P"); numbers written as words; short sentences; `[pause]` marks a pause; "ID" is spoken "I D"; the closing never names another video.
- **Length:** about 130 spoken words a minute at speed 0.8, so 650 words is about 5 minutes.
- **Accuracy:** every number and name was taken from the code, the tests or the configuration, not from the design text alone; what was checked is listed in each script's header.

Checked against `suggest-service` (`core/Trie`, `QueryText`, `service/IngestService`, `SnapshotService`, `store/QueryStore`, `api/TypeaheadController`, `application.yml`), `deploy/compose/nginx.conf`, the ADRs, [09 API](../09-api-catalogue.md) and the tests in `TrieTest` and `TypeaheadIT`.
Decay examples are computed from the stored formula `score × 0.5^(Δt / half-life)` with a seven day half-life. Said plainly: matches only the start of the whole query; no personalisation, no typo tolerance, no multi-language ranking;
nothing load tested end to end (measured: the trie built from 300,000 queries in about half a second on a laptop; every prefix equals a brute-force scan; 3,200 concurrent searches with concurrent flushes lost none).
