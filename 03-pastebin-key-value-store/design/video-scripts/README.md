# Video scripts


| # | Script |
|---:|---|
| 0 | [The Dynamo-style store and the pastebin on top](00-overview.md) |
| 1 | [Consistent hashing and replication](01-ring-and-replication.md) |
| 2 | [Vector clocks and conflicts](02-vector-clocks.md) |
| 3 | [Quorums, sloppy quorum, hinted handoff, read repair](03-quorums-and-handoff.md) |
| 4 | [Paste ids, delete tokens and expiry](04-pastes.md) |
| 5 | [What is not durable yet](05-durability-gap.md) |

## Rules for every script

- **Pipeline:** videokit narration with Piper `en_US-amy-medium` at speed 0.8, −16 LUFS; slides laid out at 1920×1080 and encoded at 3840×2160. Files are prepared, never uploaded.
- **Scenes:** each has *On screen* (what is shown, with real values) and *Narration* (what is said). A step shows its input and its result in separate labelled boxes, input first.
- **Narration:** third-person credit in the opening ("This video is presented by Jayasekhar Konduru"); acronyms spoken letter by letter ("U R L", "H T T P"); numbers written as words; short sentences; `[pause]` marks a pause; "ID" is spoken "I D"; the closing never names another video.
- **Length:** about 130 spoken words a minute at speed 0.8, so 650 words is about 5 minutes.
- **Accuracy:** every number and name was taken from the code, the tests or the configuration, not from the design text alone; what was checked is listed in each script's header.

Checked against `kv-node` (`core/HashRing`, `Coordinator`, `VectorClock`, `application.yml`: n 3, r 2, w 2, 128 virtual nodes, 500 ms timeout),
`paste-service`, the ADRs, [09 API](../09-api-catalogue.md) and [14](../14-capacity-and-performance.md). Said plainly: nothing is durable (memory only),
there is no anti-entropy and no load test, and the only failure measured end to end is one node stopped (20 of 20 pastes, 14 hints delivered).
