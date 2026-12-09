# Video scripts

Scripts for the videos in the [video plan](../VIDEO-PLAN.md). Written first, checked against the code, rendered later.

| # | Script |
|---:|---|
| 0 | [File storage and sync: chunks, versions, journal](00-overview.md) |
| 1 | [Content-defined chunking](01-chunking.md) |
| 2 | [Proof of possession and cross-user dedup](02-proof-of-possession.md) |
| 3 | [Commit, versions and conflicted copies](03-commit-and-conflicts.md) |
| 4 | [The change journal and long polling](04-journal-and-long-poll.md) |
| 5 | [Garbage collection safely](05-garbage-collection.md) |

## Rules for every script

- **Pipeline:** videokit narration with Piper `en_US-amy-medium` at speed 0.8, −16 LUFS; slides laid out at 1920×1080 and encoded at 3840×2160. Files are prepared, never uploaded.
- **Scenes:** each has *On screen* (what is shown, with real values) and *Narration* (what is said). A step shows its input and its result in separate labelled boxes, input first.
- **Narration:** third-person credit in the opening ("This video is presented by Jayasekhar Konduru"); acronyms spoken letter by letter ("U R L", "H T T P"); numbers written as words; short sentences; `[pause]` marks a pause; "ID" is spoken "I D"; the closing never names another video.
- **Length:** about 130 spoken words a minute at speed 0.8, so 650 words is about 5 minutes.
- **Accuracy:** every number and name was taken from the code, the tests or the configuration, not from the design text alone; what was checked is listed in each script's header.

Checked against `sync-service` (`core/Chunker`, `Paths`, `service/SyncService`, `store/SyncStore`, `application.yml`), `tests/e2e/SyncSmoke.java`, the ADRs, [09 API](../09-api-catalogue.md) and the tests in `ChunkerTest` and `SyncIT`.
The smoke test uses a smaller chunker (64 KiB minimum, 256 KiB average, 1 MiB maximum) so a 6 MB file gives 23 chunks; the service's standard chunker is 256 KiB, 1 MiB, 4 MiB. Said plainly: nothing load tested; the capacity numbers are arithmetic;
the proof of possession sends every byte once per user (a challenge-response is open); no text merge; one commit at a time per user. Measured: a 200 byte insertion sent 1 of 23 chunks, 10 devices on one base gave one winner and nine conflicted copies, 40 concurrent commits gave journal numbers 1 to 40.
