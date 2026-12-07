# 1. The PostgreSQL queue: SKIP LOCKED and leases

Length: about 8 minutes (about 1,000 words). Checked against: [ADR 0001](../adr/0001-postgres-outbox-queue.md), `Store.claim`, `delivery/Dispatcher.java`, `application.yml` (poll 500 ms, batch 50, lease 60 s), [14 capacity](../14-capacity-and-performance.md). The claim SQL on screen is copied from the code.
Acronyms spelled out: SQL, SKIP LOCKED (a PostgreSQL locking option), ACID not used.

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. The usual answer for a queue is a message broker. Here the answer is a table. This video shows why that works, and where it stops working.

## Scene 2: The two writes problem (90 s)
**On screen:** INPUT: accept notification → write to database, then publish to broker. Two crash points marked: after the first write; before the second. RESULT: stored but never sent, or sent but not stored.
**Narration:** With a broker there are two writes. Store the notification, then publish it. A crash between them leaves a notification stored but never sent. Reverse the order, and a message is sent that was never stored. [pause] Making the table itself the queue removes the problem. Accepting and queueing are one transaction.

## Scene 3: Claiming work (130 s)
**On screen:** SQL box: `UPDATE deliveries SET status='SENDING', attempts=attempts+1, locked_until=:lease WHERE id IN (SELECT id FROM deliveries WHERE (status='PENDING' AND next_attempt_at <= :now) OR (status='SENDING' AND locked_until < :now) ORDER BY (priority='CRITICAL') DESC, next_attempt_at LIMIT :limit FOR UPDATE SKIP LOCKED) RETURNING *`.
**Narration:** Here is the claim, in one statement. The inner select finds due deliveries: pending ones whose time has come, and sending ones whose lease has expired. Critical messages go first, then the oldest due. [pause] The key words are for update skip locked. Each row the select picks is locked. A second pod running the same statement at the same moment skips the locked rows, and takes others. It never waits, and it never takes the same row. [pause] The update marks the rows as sending, adds one attempt, and sets the lease. Returning gives the rows back to the caller, in the same step.

## Scene 4: The lease (100 s)
**On screen:** timeline. Worker A claims at t = 0, lease until t = 60 s, crashes at t = 5 s. At t = 61 s Worker B's claim finds `SENDING` with `locked_until < now` → takes it.
**Narration:** Now a worker crashes after claiming. The row stays in the sending state. Nobody would ever touch it again, except for the lease. Sixty seconds later, the lease has expired, and the claim statement picks the row up like any other. [pause] The test crashes a worker on purpose and sees another take over. The cost: the delivery may be sent twice, if the crash came after the provider accepted it. We accept that, and explain it in the next video on retries.

## Scene 5: The proof (60 s)
**On screen:** test: 6 dispatcher threads × 10 rounds over 150 queued deliveries. RESULT: zero double sends, empty queue.
**Narration:** The test runs six dispatcher threads, ten rounds each, over one hundred fifty queued deliveries. When it finishes, every delivery was sent exactly once, and the queue is empty. It runs against a real PostgreSQL in a container.

## Scene 6: Where it stops (70 s)
**On screen:** limit: a few thousand claims a second; exit: partition by `hash(user_id)` or relay the outbox to Kafka.
**Narration:** A table as a queue has limits. The database carries the queue's load, which is fine to a few thousand claims a second. The exit is known. Split the table by a hash of the user, or send from the table to Kafka through a relay, keeping the table as the truth. The claim query has not been measured at ten million rows. That is on the list.

## Scene 7: Closing (15 s)
**Narration:** One transaction in, skip locked out, and a lease for the crashes. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
