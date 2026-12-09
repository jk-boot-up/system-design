# 2. Holds and lazy expiry

Length: about 6 minutes (about 780 words). Checked against: [ADR 0002](../adr/0002-lazy-expiry.md), [07 state](../07-state-diagrams.md), `store/BookingStore.java` (`seatMap`, `sweep`), `service/BookingService.java` (`hold`, `sweep`), `application.yml` (`hold-ttl: 120s`, `sweep-interval: 5s`, `max-seats-per-hold: 6`), tests `anExpiredHoldFreesItsSeatsWithoutTheSweeperAndCannotBeConfirmed`, `oneLiveHoldPerBuyerLimitsAndValidation`.
Acronyms spelled out: SQL, TTL.

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. A hold must end. If a buyer walks away, the seats must come back. The obvious tool is a timer. This design uses no timer at all for correctness.

## Scene 2: What a hold is (80 s)
**On screen:** hold: up to 6 seats, 120 s by default (event can set 5 to 1,800 s). One live hold per buyer per event. Hold states: ACTIVE, PAYING, CONFIRMED, EXPIRED, RELEASED.
**Narration:** A hold keeps up to six seats for a time. The default is a hundred twenty seconds, and each event can choose between five seconds and thirty minutes. A buyer can have only one live hold for each event. That stops one person from hoarding the room. [pause] A hold ends in one of four ways. It is confirmed, it expires, the buyer releases it, or payment is in progress.

## Scene 3: Time is data (110 s)
**On screen:** a seat row: `status = HELD`, `hold_expires_at = 12:02:00`. INPUT: a buyer asks at 12:02:01 with no sweeper running. Test: `hold_expires_at <= now` → the seat counts as AVAILABLE. RESULT: the hold succeeds; the old hold is stale.
**Narration:** Every held seat carries the time its hold ends. Here is the input. The hold ended at two minutes past twelve. A buyer asks one second later. And suppose every background job is down. [pause] The question is simple: is the end time at or before now? Yes. So the seat counts as available, right now. The new buyer locks the row, sees it, and takes it. [pause] The seat map shows it as available too. The expiry is decided by comparing times, in the same query that reads the seat, so it is exact.

## Scene 4: The sweeper only tidies (80 s)
**On screen:** sweeper every 5 s: `UPDATE holds SET status='EXPIRED' … LIMIT 500 SKIP LOCKED` → free the seats.
**Narration:** A sweeper does still run, every five seconds. It marks ended holds as expired, and sets their seats back to available, in batches of five hundred. This keeps the counts and the tables tidy. But nothing depends on it. If it stops, seats still become available on time, and only the numbers lag. [pause] A timer in Redis would be one more part that can fail, and a failure would leave seats stuck.

## Scene 5: A stale hold of your own (50 s)
**On screen:** buyer has an expired ACTIVE hold, asks for new seats → old hold set EXPIRED, seats freed, new hold made. A live hold → `409 ALREADY_HAS_HOLD`.
**Narration:** What if a buyer asks again after their own hold ran out, before the sweeper noticed? The old hold is marked expired on the spot, and the new one is made. If the old hold is still live, the answer is four zero nine, already has a hold.

## Scene 6: Expired holds cannot be paid (50 s)
**On screen:** `POST /api/v1/holds/{id}/confirm` after expiry → `410 HOLD_EXPIRED`.
**Narration:** And an expired hold cannot be paid. The confirm call checks the time and the state in the same statement that starts payment. After the end, the answer is four ten.

## Scene 7: Closing (15 s)
**Narration:** Time kept as data cannot be late. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
