# Video scripts

Scripts for the videos in the [video plan](../VIDEO-PLAN.md). Written first, checked against the code, rendered later.

| # | Script | Plan row |
|---:|---|---|
| 0 | [The URL shortener: architecture and the three request paths](00-overview.md) | 0 |
| 1 | [Requirements and capacity](01-requirements-and-capacity.md) | 1 |
| 2 | [Making short keys](02-short-keys.md) | 2 |
| 3 | [The redirect path](03-redirect-path.md) | 3 |
| 4 | [Clicks without slowing redirects](04-clicks.md) | 4 |
| 5 | [Sharding and growth](05-sharding-and-growth.md) | 5 |
| 6 | [Security, observability and runbooks](06-operating-it.md) | 6 |

## Format of a script

- **Header:** length target, the documents and code the script is checked against, the acronyms spelled out in it.
- **Scenes:** each has *On screen* (what is shown, with the real values) and *Narration* (what is said).
- **Input and result apart:** a step shows its input and its result in separate labelled boxes, input first.
- **Narration rules:** third-person credit in the opening; acronyms spoken letter by letter ("U R L", "H T T P"); numbers
  written as words; short sentences; `[pause]` marks a pause; "ID" is spoken "I D"; the closing never names another video.
- **Length:** about 130 spoken words a minute at speed 0.8, so 650 words is about 5 minutes.

## Accuracy review (done before rendering)

Every number and name in the scripts was taken from the code or the tests, not from the design text. Checking found
four places where the design documents had drifted from the code; they were corrected to match the code:

| Document said | Code does | Where fixed |
|---|---|---|
| Redis link entry lives 24 hours | one hour, plus or minus ten percent, never past the link's expiry (`application.yml`, `LinkResolver.ttlFor`) | SPEC, 04 |
| Click event carries country and user-agent class | `{key, ts, client}` with client browser, bot or other; no country, no IP (`AsyncClickSink`, `ClickEvent`) | SPEC, 02, 10, 12 |
| Tombstone lives ten minutes | ten minutes when url-service writes it on delete; one hour when redirect-service writes it for a link it found deleted or expired | 04 |
| Cache hit ratio from a counter | the in-process level is not counted, so the ratio is one minus (db plus db_miss) over requests (already in 13) | none needed |

Still open and said plainly in the scripts: the 20,000 redirects a second target was never measured (the laptop reached
about 6,600), creation was never load tested, sharding is a design and not built, and the deny-list and report endpoint
do not exist yet.
