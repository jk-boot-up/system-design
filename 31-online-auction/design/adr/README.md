# Decision records

Each record says what else was possible, what that would have cost here, and when the other choice is the better one.

| Record | Decision |
|---|---|
| [0001](0001-row-lock-with-batches.md) | The auction's row lock puts bids in order; a mailbox per auction batches them |
| [0002](0002-database-clock-after-the-lock.md) | One clock, the database's, read after the lock is held |
| [0003](0003-open-auction-with-secret-maximum.md) | Open, rising price with a secret maximum per bidder |
| [0004](0004-extend-instead-of-hard-end.md) | A late bid moves the end; there is no hard end |
| [0005](0005-whoever-holds-the-lock-closes.md) | Closing is a guarded change of the row, by a job or by a late batch |
| [0006](0006-server-sent-events-with-full-state.md) | Live prices by server-sent events, each with the complete state |
| [0007](0007-redis-for-speed-database-for-truth.md) | Redis publish/subscribe between nodes, repaired by a periodic re-read |
| [0008](0008-outbox-over-http-for-the-payment.md) | An outbox and signed HTTP to the settlement service, without a broker |
