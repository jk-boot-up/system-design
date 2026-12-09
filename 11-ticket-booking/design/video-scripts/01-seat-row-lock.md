# 1. The seat row is the lock

Length: about 7 minutes (about 850 words). Checked against: [ADR 0001](../adr/0001-seat-row-is-the-lock.md), `store/BookingStore.java` (`lockSeats`, `markHeld`), `service/BookingService.java` (`hold`), test `fiftyBuyersRaceForOneSeatAndExactlyOneWins`.
Acronyms spelled out: SQL, ID (I D).

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. How do you make sure a seat is sold once? You could write a lock, or a queue, or a clever protocol. Here the answer is smaller: the seat row itself.

## Scene 2: The ideas we did not use (110 s)
**On screen:** four crossed-out ideas. REDIS LOCK PER SEAT: a second system that can disagree; can expire in the middle. RETRY WITH VERSION CHECKS: fine for one seat, wasteful for sets. ONE QUEUE PER EVENT: limits throughput. APPLICATION LOCK: not shared between nodes.
**Narration:** There are several common ideas. A lock in Redis for each seat. But now two systems must agree about a seat, and a lock can expire while the work is still going. [pause] Optimistic updates with a retry. They work for one seat, but wasteful for a set of seats, where one conflict means starting again. [pause] A single queue for each event. It is correct, but it limits how fast an event can sell. [pause] And a lock in the application cannot be shared between two nodes.

## Scene 3: The row (100 s)
**On screen:** table `seats`: `(event_id, seat_id)` primary key, `status`, `hold_id`, `hold_expires_at`. Statement: `SELECT … FROM seats WHERE event_id = ? AND seat_id = ANY(?) ORDER BY seat_id FOR UPDATE`. A check constraint ties the status to the other columns.
**Narration:** Each seat is a row. The database already knows how to lock a row. The statement says: select exactly these seats, and lock them until my transaction ends. Anyone else who wants the same row waits. [pause] The table also has a check. An available seat has no hold. A held seat has a hold and a time. A sold seat has a booking. A row that breaks these rules cannot be saved.

## Scene 4: One transaction, all or nothing (110 s)
**On screen:** INPUT: a buyer wants C-3, C-4, C-5; C-4 is already HELD by someone else. Steps: lock three rows → inspect → C-4 taken. RESULT: `409 SEATS_UNAVAILABLE {"unavailable":["C-4"]}`; nothing changed; the other two are not held.
**Narration:** Here is the input. A buyer wants three seats, and the middle one is taken. [pause] The transaction locks all three rows, and looks at them. One is taken. The whole request fails, with a list of the seats that are taken. Nothing was changed, so the other two seats are not held by accident. [pause] If all three are free, they are marked held, the hold row is written, and the transaction ends. All or nothing.

## Scene 5: Only the seats asked for (60 s)
**On screen:** two buyers, seats A-1 and B-1 → no waiting between them.
**Narration:** The lock covers only the requested rows. Two buyers who want different seats never wait for each other. So the lock cost is paid only where there is real competition.

## Scene 6: The race test (80 s)
**On screen:** 50 threads, one seat. RESULT: exactly 1 hold; 49 get `SEATS_UNAVAILABLE`; the seat is HELD by one hold.
**Narration:** The test starts fifty threads at once. All want the same seat. When they finish, exactly one has a hold. Forty nine were refused. This runs against a real PostgreSQL, since the point of the test is the database's behaviour.

## Scene 7: Closing (15 s)
**Narration:** Let the database do the one thing it is best at. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
