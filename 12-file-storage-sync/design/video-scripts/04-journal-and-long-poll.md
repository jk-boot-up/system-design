# 4. The change journal and long polling

Length: about 7 minutes (about 850 words). Checked against: [ADR 0002](../adr/0002-account-lock-journal.md), `store/SyncStore.java` (`lockAccount`, `nextSeq`), `service/SyncService.java` (`changes`), tests `theChangeJournalIsGapFreeEvenWithConcurrentCommits`, `aLongPollReturnsAsSoonAsSomethingChanges`.
Acronyms spelled out: API, SQL, ID (I D), HTTP.

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. A device that was off for a day must catch up, without missing a thing. For that it needs an ordered list of changes, with no holes. Making one is harder than it sounds.

## Scene 2: The cursor idea (80 s)
**On screen:** `GET /api/v1/changes?cursor=41&limit=100` → `{changes:[{seq:42,…},{seq:43,…}], nextCursor:43, hasMore:false}`. The device stores 43.
**Narration:** Each device remembers a cursor, the number of the last change it applied. It asks for changes after it. The server answers with them in order, and the new cursor. Simple, as long as the numbers are in the order of commit.

## Scene 3: The hole (120 s)
**On screen:** INPUT: two commits at once with `bigserial`: T1 takes number 7, T2 takes 8. T2 commits first. A device reads → sees 8, sets cursor 8. T1 commits 7 later. RESULT: the device never sees 7.
**Narration:** Here is the input. The journal uses a database counter. Two commits run at once. The first takes number seven, the second takes eight. The second finishes first. [pause] A device reads at that moment. It sees eight, and moves its cursor to eight. Then seven commits. [pause] The result: the device asks for changes after eight, and never sees seven. A file is lost for that device, silently. Counters give uniqueness, not commit order.

## Scene 4: The account lock (110 s)
**On screen:** `SELECT cursor FROM accounts WHERE owner = ? FOR UPDATE`, then `cursor = cursor + 1` → the number for this change. All in the commit transaction.
**Narration:** The fix is to make the number part of the transaction. Each user has one row in an accounts table, with a cursor. Every commit locks that row, adds one, and uses the result as the sequence number. [pause] Now two commits by the same user cannot overlap. The second waits for the first to finish. So the number order is the commit order, and there are no holes. [pause] The price is one commit at a time for one user. Each takes milliseconds, far more than a person produces. Different users never wait for each other. The chat project uses the same pattern.

## Scene 5: The test (60 s)
**On screen:** 40 concurrent commits by one user → journal numbers exactly 1 to 40.
**Narration:** The test runs forty commits at once for one user. The journal then holds the numbers one to forty. None missing, none twice.

## Scene 6: Long polling (110 s)
**On screen:** `GET /api/v1/changes?cursor=43&wait=30`. Loop every 250 ms: any changes after 43? yes → answer now; no, and 30 s passed → answer empty with the same cursor.
**Narration:** How does a device learn of a change quickly? Asking every second wastes requests. Instead, the device sends a long poll with a wait of up to thirty seconds. [pause] The server checks. If there is nothing, it looks again every two hundred fifty milliseconds, and holds the request open. The moment a change exists, it answers. If thirty seconds pass, it answers empty, and the device asks again. [pause] A test checks that the poll returns as soon as a commit happens. This is simple, and costs a held request for each device.

## Scene 7: Closing (15 s)
**Narration:** Give the order to the database, and the order will be real. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
