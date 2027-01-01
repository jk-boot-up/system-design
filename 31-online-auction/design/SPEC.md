# Specification

An online auction house: sellers offer items for a limited time, bidders compete, the highest bidder pays. Items, people and amounts in this folder are invented.

## 1. What makes it hard

1. **Order.** Many people bid on the same item in the same moment, on different machines. There must be one order, and everybody must be told the truth about it.
2. **Time.** The end is a border: one bid is in time and the next is not. Clocks disagree.
3. **One hot item.** The load is not spread evenly. A popular auction gets most of it, in its last minute, and it cannot be split.
4. **Money.** One ending, one winner, one charge, whatever crashes in between.
5. **Many watchers.** For each bidder there may be a hundred people who look on.

## 2. People and what they do

| Person | Can |
|---|---|
| Seller | Create an auction with a start price, an optional hidden reserve and a length; cancel it while nobody has bid; see that the item was sold |
| Bidder | Enter a maximum, raise it, see whether they lead, be told when they are outbid or have won |
| Viewer | See the price, the end and the history live, without an account |
| Operator | See health and metrics, find a settlement, act on the runbooks |

## 3. The bidding rules

All amounts are whole cents in one currency. `step(p)` is the smallest raise at the price `p`:

| Price below | €10 | €100 | €500 | €1,000 | €5,000 | €10,000 | above |
|---|---|---|---|---|---|---|---|
| Step | €0.50 | €1 | €5 | €10 | €25 | €50 | €100 |

1. A bid is a **maximum**. The bidder pays only what is needed to lead.
2. The first bid must reach the start price. It leads at the start price, whatever its maximum is.
3. Any later bid of another person must reach `price + step(price)`. The API calls this `minimumBid`.
4. If the new maximum is **higher** than the leader's, the newcomer leads. The new price is `old maximum + step(old maximum)`, but never more than the newcomer's own maximum.
5. If it is **not higher**, the leader stays. The new price is `new maximum + step(new maximum)`, but never more than the leader's maximum. The bid counts, and its bidder is outbid at once.
6. On a **tie** the earlier bid leads, at exactly that amount.
7. The leader can raise their own maximum. The price stays. They cannot lower it, and a bid can never be taken back.
8. **Reserve.** If a maximum reaches the hidden reserve, the price is at least the reserve from then on. If the reserve is not reached at the end, nothing is sold. Everybody sees *whether* it is reached, not how high it is.
9. Sellers cannot bid on their own items.

### An example

Start price €50, no reserve.

| Bid | Leader | Price | Next bid from | Why |
|---|---|---|---|---|
| Asha, maximum €120 | Asha | €50 | €51 | No rival yet |
| Ben, maximum €80 | Asha | €81 | €82 | One step above €80 |
| Chen, maximum €200 | Chen | €125 | €130 | One step (€5) above €120 |
| Ben, maximum €90 | Chen | €125 | €130 | Refused: below €130 |

`BidRulesTest` contains this example. It also compares 2,000 random auctions with an independent way to find the winner.

## 4. The rules about time

1. Only the database's clock counts, read after the auction's row is locked. A bid counts at the moment when it is put in order.
2. The auction is open from `startsAt` (included) to `endsAt` (not included).
3. If a bid by someone other than the leader is accepted with less than **30 seconds** left, `endsAt` becomes "now + 30 seconds".
4. There is no limit to extensions. [Decision 0004](adr/0004-extend-instead-of-hard-end.md) shows why they stop by themselves.
5. An auction lasts between 5 seconds (useful for demos) and 30 days.

## 5. What the system promises

| Promise | How it is kept | Where it is tested |
|---|---|---|
| All accepted bids of an auction have numbers 1, 2, 3 … without a gap, and replaying them gives exactly the stored state | Row lock, pure rules | `twoNodesAndManyBiddersMakeOneOrderThatCanBeReplayed` |
| A bid that was confirmed is saved | The answer is sent after the commit | same test |
| The same bid sent again counts once and gets the first answer, also from another node and after the price has moved | Unique key in the `bid` table | `theSameBidSentManyTimesAtOnceCountsOnce`, `aRetryAfterThePriceMovedOnGetsItsFirstAnswer` |
| An auction ends once, never before its end | Guarded change under the lock | `manyClosersAndLateBiddersEndEachAuctionExactlyOnce` |
| Each sale is handed over at least once and charged once | Outbox, primary key, provider key | `aLostAnswerMeansTheOrderComesTwiceWithTheSameContent`, `theProcessDiesBetweenTheChargeAndTheRecordAndTheBuyerPaysOnce` |
| Nobody but the leader sees the leader's maximum | It is not in any shared type | `aBidderSeesTheirOwnMaximumAndNobodyElseDoes` |
| A viewer is never behind for long, even without Redis | Periodic re-read | `whileRedisIsAwayBidsGoOnAndViewersAreServedByTheReRead` |

## 6. Size and speed that the design aims for

| Property | Goal |
|---|---|
| Open auctions | 200,000 |
| Bids at the evening peak | 1,000 a second in total |
| Bids on one auction | at least 1,000 decided a second, accepted or refused |
| Viewers at the same time | 100,000 |
| Bid, 99 of 100 | answered within 300 ms at normal load |
| New price on the screen, 99 of 100 | within 1 s; within 3 s while Redis is down |
| Ending after `endsAt`, 99 of 100 | within 1 s |

The arithmetic behind these numbers and what was measured is in [14 Capacity and performance](14-capacity-and-performance.md).

## 7. When something fails

| Failure | Bidders notice | Data |
|---|---|---|
| One auction node dies | Open requests fail; the retry with the same key works on another node. Streams reconnect | Nothing lost |
| Redis is down | Nothing | Nothing stored there |
| Settlement service is down | Nothing; the payment comes later | Orders wait in the outbox |
| Payment provider is slow or silent | The state stays `DUE` | Asked again with the same key |
| PostgreSQL is down | Bids get 503 `OUTCOME_UNKNOWN`; the last price stays on the screen | Nothing confirmed is lost |
| Too many bids on one auction | 503 `BUSY` with `Retry-After` for some | Other auctions are not affected |

When the database was away at the moment of the end, bids during that time were refused. The auction ends as soon as the database is back. A pause for all open auctions would be fairer
and is described in the [runbooks](15-runbooks.md); it is a decision for people.

## 8. Not part of it

- Search, pictures, categories, ratings, messages between people, delivery.
- Real payments. The provider is simulated by a table that honours keys. No card data exists here.
- A real login. Development tokens stand in for one; they are switched off by default.
- A second offer to the next bidder when the winner does not pay. The settlement becomes `UNPAID` and people decide. The bids needed for it are in the history.
- E-mail and push messages. Notices are saved and shown through the API; a sender would read the same table.
- Finding sellers who bid through a second account. [12 Security](12-security-design.md) says what the data would allow.
