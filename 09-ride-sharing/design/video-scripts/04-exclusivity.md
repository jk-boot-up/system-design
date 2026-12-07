# 4. One driver, one trip: the database enforces it

Length: about 6 minutes (about 780 words). Checked against: [ADR 0002](../adr/0002-database-enforces-exclusivity.md), `store/TripStore.java`, the integration tests (12 racing riders, 3 drivers), `db/migration`.
Acronyms spelled out: SQL, API.

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. Two riders ask at the same moment, and both see the same nearest driver. One of them must lose. Who decides?

## Scene 2: Checking in the application fails (100 s)
**On screen:** INPUT: two requests, A and B. A: "is D1 free?" yes. B: "is D1 free?" yes. A offers D1. B offers D1. RESULT: D1 holds two trips.
**Narration:** The obvious way is to ask in code: is this driver free? If yes, offer. Here is the input. Request A asks, and the driver is free. Request B asks at the same moment, and the driver is still free. Both offer. [pause] Here is the result. One driver, two trips. Any check followed by an action has this gap. A lock across servers could close it, but that is slow and hard to get right.

## Scene 3: A rule in the table (100 s)
**On screen:** two partial unique indexes: one active trip per driver (status OFFERED, ACCEPTED or IN_PROGRESS) and one per rider (also while SEARCHING). Request B's `UPDATE` violates it → fails at once.
**Narration:** The fix is to put the rule where it cannot be skipped: in the database. A partial unique index says at most one active trip for each driver, and one for each rider. For a driver, active means offered, accepted or in progress. For a rider it also includes searching, so a rider cannot have two requests open. [pause] Now the second request does not ask. It just tries to write. The database accepts one, and refuses the other, atomically. No lock between servers is needed.

## Scene 4: The loser moves on (60 s)
**On screen:** loser catches the violation → tries the next candidate in the sorted list.
**Narration:** The loser sees the refusal at once. It takes the next nearest candidate, and tries again. A race is not an error, it is a normal step.

## Scene 5: Even a bug cannot break it (50 s)
**On screen:** "a mistake in the service layer cannot double book".
**Narration:** There is a bonus. If someone writes a bug in the service code, the index still holds. A driver cannot get two trips, whatever the code does. The rule does not rely on every developer remembering it.

## Scene 6: The test (70 s)
**On screen:** twelve riders request together; three drivers. RESULT: exactly 3 offers; no driver with two active trips; the other 9 get `NO_DRIVERS` or wait for the next round.
**Narration:** The test sends twelve requests together, with three drivers available. When it finishes, exactly three offers exist. No driver has two active trips. Nine riders found no one, which is correct.

## Scene 7: Closing (15 s)
**Narration:** Put the rule in the database, and let the race decide. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
