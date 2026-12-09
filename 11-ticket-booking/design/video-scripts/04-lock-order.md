# 4. Avoiding deadlocks with ordered locks

Length: about 5 minutes (about 650 words). Checked against: [05 sequence](../05-sequence-diagrams.md), [ADR 0001](../adr/0001-seat-row-is-the-lock.md), `service/BookingService.java` (`ids = requested.stream().sorted()`), `store/BookingStore.java` (`ORDER BY seat_id FOR UPDATE`), `core/SeatLabels.java`, test `overlappingSeatSetsInAnyOrderNeitherDeadlockNorOversell`.
Acronyms spelled out: SQL.

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. Locking one seat is easy. Locking several is where the danger starts. Two buyers, each holding what the other needs, and both waiting. That is a deadlock.

## Scene 2: The deadlock (90 s)
**On screen:** INPUT: buyer 1 wants C-3 then A-1. Buyer 2 wants A-1 then C-3. Time: 1 locks C-3; 2 locks A-1; 1 waits for A-1; 2 waits for C-3. RESULT: both wait forever (the database aborts one).
**Narration:** Here is the input. Buyer one asks for seats C three and A one. Buyer two asks for the same two, in the other order. [pause] Buyer one locks C three. Buyer two locks A one. Now buyer one needs A one, and buyer two needs C three. Each waits for the other. [pause] That is the result. Neither can proceed. The database would notice, and cancel one of them, but a customer would see an error for a perfectly valid request.

## Scene 3: One order for everyone (100 s)
**On screen:** the code sorts the names, and the SQL has `ORDER BY seat_id`: both buyers lock A-1 first, then C-3. RESULT: buyer 2 waits for buyer 1, then finds A-1 and C-3 held → `409`; no cycle.
**Narration:** The fix is old and simple. Everyone locks in the same order. The seat names are sorted, and the statement orders the rows by seat name. [pause] Now both buyers want A one first. One gets it. The other waits. The first buyer then locks C three, finishes, and releases both. The second buyer continues, sees the seats are held, and is refused cleanly. A wait that always ends cannot be a cycle.

## Scene 4: A note on sorting (50 s)
**On screen:** text order: `A-1, A-10, A-2`. Seat names: `[A-Z]{1,3}-[0-9]{1,4}`.
**Narration:** The order is by text, not by number. So A ten comes before A two. That does not matter. Any order that is the same for everyone prevents the cycle. Seat names are checked against a pattern, so every name sorts the same way on every node.

## Scene 5: The test (70 s)
**On screen:** 60 buyers, 20 seats, each wants a random triple, in a random order. RESULT: finishes, no deadlock error, no seat held by two holds, no oversell.
**Narration:** The test uses sixty buyers and twenty seats. Each buyer wants a random set of three seats, listed in a random order. Many sets overlap. The test finishes. There is no deadlock. And no seat is held by two buyers.

## Scene 6: Closing (15 s)
**Narration:** When many locks are needed, agree on an order. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
