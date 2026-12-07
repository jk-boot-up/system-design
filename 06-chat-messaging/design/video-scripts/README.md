# Video scripts


| # | Script |
|---:|---|
| 0 | [Chat: nodes, WebSockets, PostgreSQL and Redis](00-overview.md) |
| 1 | [Ordering messages: a per-conversation sequence](01-sequence.md) |
| 2 | [Fan-out across nodes with Redis](02-fanout.md) |
| 3 | [Presence with expiring keys](03-presence.md) |
| 4 | [Reconnecting, read cursors and receipts](04-sync-and-receipts.md) |
| 5 | [Protecting the node: tokens, frame limits, slow consumers](05-protection.md) |

## Rules for every script

- **Pipeline:** videokit narration with Piper `en_US-amy-medium` at speed 0.8, −16 LUFS; slides laid out at 1920×1080 and encoded at 3840×2160. Files are prepared, never uploaded.
- **Scenes:** each has *On screen* (what is shown, with real values) and *Narration* (what is said). A step shows its input and its result in separate labelled boxes, input first.
- **Narration:** third-person credit in the opening ("This video is presented by Jayasekhar Konduru"); acronyms spoken letter by letter ("U R L", "H T T P"); numbers written as words; short sentences; `[pause]` marks a pause; "ID" is spoken "I D"; the closing never names another video.
- **Length:** about 130 spoken words a minute at speed 0.8, so 650 words is about 5 minutes.
- **Accuracy:** every number and name was taken from the code, the tests or the configuration, not from the design text alone; what was checked is listed in each script's header.

Checked against `chat-service` (`realtime/*`, `core/ChatService`, `store/ChatStore`, `application.yml`), the ADRs, [09 API](../09-api-catalogue.md) and the SPEC protocol.
Said plainly: tokens are minted by a development endpoint (no real identity provider); nothing was measured at connection scale; the verified results are 40 concurrent
sends gap-free across two nodes and a flooding test.
Code fact found while checking: Redis channels are per user (`chat:user:{id}`, one publish for each member), not per conversation; the diagrams in 11 and the walkthrough
were corrected to say so.
