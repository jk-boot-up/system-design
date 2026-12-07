# Ticket booking: plan
1. Data model where the seat row is the lock; hold, pay, sell state machine. ✅
2. Hold: all-or-nothing, ordered locking, lazy expiry, one live hold per buyer. ✅
3. Confirm: payment outside the transaction, hold protected while paying, idempotent, refund on loss. ✅
4. Waiting room in Redis for flash sales. ✅
5. Deploy and end-to-end journey. ✅
6. Open: real payment provider and webhooks, reconciliation of payments that outlive a crash, seat-map push (SSE), per-event sharding, numbered/unnumbered (general admission) inventory, refunds and transfers, bot defence (CAPTCHA, device limits), load test.
