# Security

## What is worth attacking

A search engine reads text written by strangers and shows it to other strangers. The first danger is therefore the content itself, then the cost of a single request, then manipulation of the order.

| Threat | Answer in the code | Left open |
|---|---|---|
| A page contains `<script>`, and its snippet runs in the reader's browser | `SnippetMaker` escapes every character that means something in HTML and adds only its own `<em>`; the content security policy forbids inline scripts; the page sets all other values as text | |
| A result address `javascript:…` | only `http` and `https` with a host are accepted | the search page shows addresses as text, not as links |
| A query that is expensive on purpose | at most 300 characters and 16 words, `from + size` ≤ 200, a deadline that also stops the leaf, 64 searches at once in a root, 4 in a leaf | limits per address belong to the edge |
| Going around the cache to cause load | `cache=false` works only with `SEARCH_FAULTS=true` | many different queries still pass; again a matter for the edge |
| Somebody writes or deletes pages | a bearer token, compared in constant time; crawl times keep old messages from undoing new ones | one shared token; a real installation gives each crawler its own identity |
| Somebody calls a leaf directly | network policy: only roots reach leaves; a shared secret as second lock; ports bound to `127.0.0.1` in compose | traffic inside the cluster is not encrypted; a service mesh would add it |
| A leaf answers for a shard that it does not hold, because addresses were given out again | every call names its shard; another leaf refuses with 421 and the root asks the next copy | |
| A damaged or exchanged index file | a checksum over the whole file, checked when it is opened | CRC-32 finds accidents, not forgeries; whoever can write to the volume has won already |
| Keyword stuffing | BM25 levels off: a word never adds more than its idf. PageRank needs links from pages that are linked themselves | link farms; needs trust values and people |
| SQL injection | only prepared statements; the query of a reader never reaches the database at all | |

## Secrets

`SEARCH_INTERNAL_TOKEN` and `SEARCH_ADMIN_TOKEN` have no default and must have at least 16 characters, or the program does not start. The values in `compose.yaml` are for this computer only. In Kubernetes they come
from `search-secrets`, which the platform creates.

## Privacy

What people search for is more private than most things they write. The program writes no query into its log and no query into a metric. The cache keeps the words for ten seconds in memory. Whoever adds query logs, for
example to learn better ranking, must decide first how long, for whom, and with which identifiers removed.

## The container

It runs as user 10001 with a read-only root file system, without privileges, and may write only to `/tmp` and to its index volume. The workflow scans the image for critical vulnerabilities that have a fix.

## Removal on request

`DELETE /v1/pages` hides a page at the next refresh. The text is still in the old segment file until a merge leaves it out. When a law demands real removal within a time limit, force a merge of the segments concerned; the
[runbook](15-runbooks.md) says how to rebuild a copy instead.
