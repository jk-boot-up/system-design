# 2. Counting searches with decay

Length: about 7 minutes (about 850 words). Checked against: [ADR 0002](../adr/0002-decayed-counter.md), [ADR 0005](../adr/0005-batch-counting-and-abuse.md), `store/QueryStore.java` (upsert), `service/IngestService.java`, `application.yml` (`half-life: 7d`, `user-searches-per-minute: 30`, `dedupe-window: 60s`, `flush-interval: 1s`, `buffer-max: 100000`), tests `popularityFadesWithTimeAndNewTrendsOvertakeOldOnes`, `oneUserCannotPushAQueryUpByRepeatingIt`, `countsAreNeverLostWhileFlushingRunsConcurrently`. The numbers are computed from the stored formula.
Acronyms spelled out: SQL, API, HTTP.

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. What is popular? Not what was searched a million times last year. What people search for now. So a count must fade.

## Scene 2: One row, one formula (110 s)
**On screen:** `score ← score × 0.5^(Δt / half-life) + n`. Half-life 7 days. INPUT: score 100 at day 0. RESULT: day 7 → 50; day 14 → 25; day 28 → 6.25. State per query: `(score, total, updated_at)`.
**Narration:** Each query has one row. It holds a score, and the time of the last update. When new searches arrive, the old score is first faded by how much time has passed, then the new count is added. [pause] The fading has a half life of seven days. Here is the input. A score of a hundred. After seven days it is fifty. After fourteen, twenty five. After twenty eight days, six and a quarter. [pause] No table of daily buckets is needed. The state has a constant size, and an update takes constant time.

## Scene 3: A trend overtakes (110 s)
**On screen:** INPUT: query A "old favourite": score 100 four weeks ago, nothing since. Query B "new trend": 20 searches today. RESULT today: A = 100 × 0.5⁴ = 6.25; B = 20 → B ranks first.
**Narration:** Here is the input. An old favourite had a score of a hundred four weeks ago, and nobody searched it since. A new trend got twenty searches today. [pause] Four weeks is four half lives. The favourite is now a hundred times one sixteenth, six and a quarter. The trend is twenty. The trend ranks first. [pause] The scores of two queries compare correctly, because fading is multiplicative, and the half life is the same for both. The test does this with a clock that it moves forward.

## Scene 4: Counting in memory (110 s)
**On screen:** `buffer.merge(query, 1, sum)`; every 1 s: for each key `buffer.remove(key)` → one batched `INSERT … ON CONFLICT DO UPDATE`. A search arriving during a flush starts a new count. A flush failure puts the counts back.
**Narration:** One database write for every search would make the hottest queries the hottest rows. Instead the node counts in memory. Once a second, it drains the counts, and writes them in one batch. [pause] A key is removed from the map before it is read. So a search that arrives at that moment begins a new count. Nothing is lost. If a write fails, the batch is put back. The test runs thirty two hundred searches while flushing, and none are lost. [pause] If a node crashes, it loses at most a second of counts.

## Scene 5: Protection at the door (100 s)
**On screen:** per user: 30 searches a minute → `429 RATE_LIMITED`. Same user, same query within 60 s → `202 {status:"ignored"}`. Buffer over 100,000 keys → `503 BUSY`.
**Narration:** Counts can be gamed. A person, or a script, could repeat a query to push it up. So there are two defences. Each user may send thirty searches a minute. Over that, four twenty nine. And the same user searching the same query within a minute is counted once. The answer says, ignored. [pause] A third protection is for the node itself. If the buffer has a hundred thousand different queries, new queries are refused with five zero three. [pause] The limits are per node. A user who spreads over nodes is still bounded. A shared rate limiter, like the second project, would be the next step.

## Scene 6: Closing (15 s)
**Narration:** Count in batches, and let old counts fade. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
