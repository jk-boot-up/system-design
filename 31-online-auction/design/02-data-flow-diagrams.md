# 02 Data flow

## What moves where

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--what-moves-where.dark.svg">
  <img alt="What moves where diagram" src="diagrams/data-flow-diagrams--what-moves-where.light.svg">
</picture>

## Where data rests, and how long

| Data | Place | Lost if the place is lost | Kept |
|---|---|---|---|
| State of an auction | `auction` row | Yes; therefore a synchronous standby in production | For ever, or moved to an archive after 90 days |
| Accepted bids | `bid` | Yes | As above; they are the proof in a dispute |
| Work to do | `outbox` | Yes | Until done |
| Notices | `notice` | Annoying | One line per person, auction and kind |
| Waiting bids | Mailbox in memory | Not a loss: nobody was told that they count | Milliseconds |
| Last known prices | Memory of a node, at most 50,000 auctions | No | Until pushed out |
| Live messages | Redis, never stored | No | Not at all |

## What is secret, and where it stops

The leader's maximum exists in two columns, `auction.leader_max` and `bid.max_amount`, and in the memory of the node that decides. `AuctionView`, the type that crosses to Redis and to the live hub, has no field for it. So
it cannot leak through a new event by accident. The name of the leader crosses to the other nodes, but the API changes it into an alias such as `Bidder 7A31C2`.
