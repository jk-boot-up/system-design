# 12 Security design

## What is worth protecting

- **The numbers.** Traffic, revenue counters, names of hosts and versions tell an attacker or a competitor a lot.
- **The alerts.** Whoever can silence them can work unseen.
- **The monitoring itself.** It reaches every service, so it is a good place to stand for an intruder.

## Threats and answers

| Threat | Answer in the code | What the platform must add |
|---|---|---|
| Somebody on the network reads metrics | `API_TOKEN` on everything under `/api/`, compared in constant time | TLS in front; network policy: only namespaces with a label may query |
| Somebody silences an alert | a silence needs a name and a reason, matches at least one label, and ends after a week at the latest; it is listed | the router accepts only the metrics servers (network policy); people go through a proxy that knows who they are |
| A target sends endless or huge text | deadline for the whole answer, 32 MB after unpacking, `sampleLimit` | |
| A compressed bomb | the limit counts unpacked bytes, and unpacking stops there | |
| A target pretends to be another | `job` and `instance` are set by the server; its own values become `exported_job` | |
| Millions of labels to fill the memory | `sampleLimit`, `maxSeries` | |
| A query that takes all memory | 20 million samples, or a quarter of the heap if that is less; 11 000 steps, 20 s, four at a time, nesting of 100 | |
| A slow regular expression in a matcher | the deadline is checked between series, **not inside** one expression: a known gap | trust in those who may query; a time limit in the proxy |
| Script in a label shown on the page | every text is escaped; the content policy allows nothing from elsewhere | |
| The scraper used to reach inner addresses | targets come only from the configuration file; no request can add one | review of changes to the configuration |
| A stolen disk | nothing in the store | encrypted volumes |

## What must not be in metrics

No names, mail addresses, tokens or customer numbers in labels. They are visible to everyone who can see a graph, they are kept for up to two years, and a single one cannot be deleted. The limit on series finds most of these mistakes, because such labels have many values.

## The containers

No root (user 10001), read-only file system, no capabilities, no new privileges. The only place that can be written is the data volume. The local stack binds its ports to 127.0.0.1 and runs without a token; this is right for one computer and for nothing else. `demo-shop` has no protection at all and never belongs anywhere but there.

## Known limits

- One token for everybody: no roles, no record of who asked what.
- Four queries that each use their full quarter of the heap at the same moment can still end the process. It starts again from its log and the twin goes on, but a budget shared by all queries would be better.
- Messages from the router are not signed. A receiver should have a secret address or accept only the router.
- The `/metrics` page and the health pages are open, because the twin and the platform read them. They hold no labels of customers' data.
