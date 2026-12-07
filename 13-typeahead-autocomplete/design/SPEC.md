# Typeahead: specification
| | |
|---|---|
| Status | Draft 1 |
| Scope | Query autocomplete for a search box: prefix → top suggestions; learning from completed searches |
| Stack | Java 25, Spring Boot 4.2, PostgreSQL 19, nginx edge |

## 1. Requirements
| ID | Requirement |
|---|---|
| F1 | `GET /suggest?q=<prefix>&limit=<n≤10>` returns the best completions, best first. |
| F2 | Ranking is popularity: searches count, old searches fade (the score halves every 7 days). Ties: shorter, then alphabetical. |
| F3 | The prefix is normalised (case, Unicode width, whitespace); a trailing space is meaningful ("new " does not match "newark"). |
| F4 | A completed search is reported with `POST /searches`; it changes suggestions within about a minute (a rebuild interval), not instantly. |
| F5 | A query is suggested only after reaching a minimum score (a rare query may be one person's private text). |
| F6 | Abuse: a user's searches are rate limited; repeating the same query within a minute counts once. |
| F7 | An administrator can block words; queries containing a blocked word are never suggested. |
| N1 | **Latency:** p99 under 10 ms at the node, because the box fires on every keystroke. |
| N2 | **Read-heavy:** reads outnumber writes by 1000:1 or more; reads never wait on writes or rebuilds. |
| N3 | Nodes are stateless; each rebuilds from the same table and converges within one rebuild interval; losing a node loses nothing. |
| N4 | Design target: 100 k suggestion requests/s at the edge, 100 M distinct queries (see 14: arithmetic plus a measured trie micro-benchmark). |

## 2. The structure
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/spec--the-structure.dark.svg">
  <img alt="The structure diagram" src="diagrams/spec--the-structure.light.svg">
</picture>
A **radix trie**: edges carry strings, so a chain of single-child nodes costs one node. Every node whose subtree has more than `k` (10) queries stores the ids of its `k` best queries, sorted. A lookup walks the prefix (a mid-edge stop is fine: the whole child subtree matches) and returns the node's list; no scanning, no sorting. Small subtrees (≤ k queries) store nothing and are enumerated, at most k items. Query ids are their rank, so merging children's lists is merging sorted integers.
**Cost:** time O(length of prefix + k); memory O(nodes × k) for big subtrees only. The structure is **immutable**: an update builds a new trie and swaps one reference.

## 3. Data flow
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/spec--data-flow.dark.svg">
  <img alt="Data flow diagram" src="diagrams/spec--data-flow.light.svg">
</picture>
**Write side.** Searches are counted in a map and written once a second as one batched upsert: the database sees one statement per second per node however many searches arrive. The stored score is `old × 0.5^(Δt / half-life) + n`, so a single row is both history and current popularity; no timeline table.
**Build.** Each node checks a cheap version (row count, last update, blocklist hash); if it changed, or the trie is 10 minutes old (decay must still apply), it streams all queries whose aged score ≥ minimum, drops blocked ones, builds a trie, swaps.
**Read side caching.** The answer for a prefix is the same for everyone, so: browser/edge `Cache-Control: public, max-age=30, stale-while-revalidate=60`; `ETag` = data version, and a conditional request gets `304` with no lookup; nginx coalesces concurrent misses for the same prefix into one request to a node; clients should also debounce (wait ~100 ms after the last keystroke) and cancel superseded requests.

## 4. Failure modes
| Failure | Behaviour |
|---|---|
| Database down | suggestions continue from the trie in memory; searches are held (until the buffer fills) and written when it returns |
| A rebuild fails | the previous trie keeps serving |
| Node restarts | builds its trie from the table in seconds, and is ready after that (readiness) |
| Node crashes with an unflushed buffer | up to one second of counts lost: acceptable for popularity statistics |
| Flood of searches | per-user throttle; buffer cap (new distinct queries dropped, 503) |
| Edge cache serves stale | for at most max-age + stale-while-revalidate; a bad suggestion lives a minute or two (blocklist then needs a rebuild: ≤ 30 s) |

## 5. Security and privacy
Suggest is public and read-only. Searches need a token (rate limit per user); only normalised query text and counts are stored, never who searched what; the minimum score and the blocklist keep private or offensive text out. Open: k-anonymity on distinct users (today: counts, deduped per user per minute), PII scrubbing (emails, card numbers) before counting, per-region and per-language tries.
