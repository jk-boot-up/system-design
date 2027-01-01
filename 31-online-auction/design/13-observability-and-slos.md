# 13 Observability and objectives

Both services offer `/actuator/prometheus` and write logs as JSON, one object per line.

## Metrics that matter

| Metric | Says | Look at it when |
|---|---|---|
| `auction_bid_time_seconds{outcome}` | Time to answer a bid, by result | Always |
| `auction_bid_batch_size` | Bids in one transaction. Near 1: quiet. Near 64: an auction is at its limit | Bids become slow |
| `auction_bid_batch_time_seconds{phase}` | Where a batch spends its time: `lock`, `decide`, `write`, `commit` | Bids become slow |
| `auction_bid_waiting` | Bids in mailboxes on this node | Bids become slow |
| `auction_bid_refused_early_total` | Bids refused without the lock | Judging the load of a hot auction |
| `auction_close_lag_seconds` | Time from `endsAt` to the ending | Always |
| `auction_ended_total{result}` | Endings by result | Comparing with settlements |
| `auction_outbox_oldest_age_seconds` | Age of the oldest work not done | Always; this is the money |
| `auction_live_viewers` | Open streams on this node | Planning, deployments |
| `settlement_attempts_total{result}` | Answers of the provider, clear or unclear | Payments are late |
| `hikaricp_connections_pending` | Threads that wait for a database connection | Everything becomes slow |

## Objectives

| Objective | Target over 30 days | How it is measured |
|---|---|---|
| Bids are answered (every answer but 5xx) | 99.95 % | Status codes at the ingress |
| Bids are answered within 300 ms | 99 % | `auction_bid_time_seconds` |
| Auctions end within 1 s of `endsAt` | 99.9 % | `auction_close_lag_seconds` |
| A sale reaches the settlement service within 5 minutes | 99.9 % | Age of the outbox |
| A new price is on the screen within 1 s | 99 % | A test viewer that bids on an auction of its own |

99.95 % leave about 21 minutes in 30 days. A refused bid (409) is a good answer. A 503 is not, even if the retry works.

## Alerts

| Alert | Condition | Urgent? | Runbook |
|---|---|---|---|
| Orders are stuck | Outbox older than 5 minutes | Yes | [Orders do not reach settlement](15-runbooks.md) |
| Auctions do not end | Close lag p99 above 5 s for 5 minutes, or open auctions that ended a minute ago | Yes | Auctions do not end |
| Bids fail | More than 1 % of bids get 5xx for 5 minutes | Yes | Bids fail |
| One auction is at its limit | Batch p99 of 64 and more than 1,000 waiting for 2 minutes | No | One auction is too hot |
| Live messages are broken | Log line "live bus not reachable", or a test viewer is late | No | Redis is away |
| Numbers do not match | Sold auctions and settlements of yesterday differ | In the morning | Compare sales and settlements |

## A check that needs no metric

Once a day, compare the history with the row for the auctions that ended: the highest `seq` in `bid`, plus one for the ending, must be the `seq` of the auction, and the leader must be the bidder with the highest and earliest maximum. A difference would mean that the core promise is
broken. The container test does the same comparison with a complete replay.
