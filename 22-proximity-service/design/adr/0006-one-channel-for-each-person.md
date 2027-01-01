# 0006: One pub/sub channel for each person

Status: accepted

## Context

Mara's phone is connected to node 1, Ilo's to node 2. When Mara moves, node 1 must reach every node that holds a connection of one of her friends. With 10
million people connected who each report every 30 seconds, that is 10,000,000 / 30 = 333,000 positions a second; with 40 friends online each, 13.3 million deliveries.
A lost position does little harm: the next one comes within 30 seconds.

## Options

| Option | What it costs |
|---|---|
| **A Redis channel for each person**; a node joins the channels of its people's friends | 10 million channels: at an estimated 100 to 200 bytes each, 1 to 2 GB over all shards; joining and leaving with each connection |
| A channel for each map cell; a node joins the cells its people look at | A node hears *everybody* in the cell and throws strangers away: in a dense cell of 2 km with 5,000 people, of whom 2 are friends, 2,500 of 2,501 messages are waste. Every move over a border changes subscriptions. Positions of strangers reach nodes that have no reason to see them |
| A registry "who is on which node", and direct calls between nodes | No broker; the registry is wrong for a moment after each reconnection, and every node talks to every node: 200 nodes make 19,900 links |
| A Kafka topic by person | Keeps what nobody wants to read again; a consumer reads whole partitions, so each node would read everything: 333,000 a second for each of 200 nodes |
| Phones ask every 30 seconds | 333,000 questions a second, each reading 40 keys; news is 15 seconds old on average |

## Decision

One channel for each person, `loc:<user>`. `SubscriptionBook` joins it for the first interested connection on the node and leaves it with the last. A Lua script
stores the latest position under a key *and* publishes it in one step, so what was heard can also be asked for.

Redis pub/sub delivers at most once. Three things close the gaps:
1. A new connection first joins the channel, then reads the stored position. The other order loses what is said in between.
2. Every 15 seconds the reconciler compares with the stored positions and the friend lists. It finds lost messages and positions that ran out.
3. Every message is a complete state with a time, so a repeated or late one is recognised and ignored.

## Consequences

- Fan-out is proportional to friends, not to the density of the city. `FriendsIT` covers each gap: late connection, lost message, frozen Redis.
- On a Redis *cluster*, plain `PUBLISH` goes to every shard. Sharded pub/sub (`SPUBLISH`) keeps a channel on one shard; the key `loc:{user}` already carries the
  hash tag for it. The local stack has a single Redis, so this change is described and not tested.
- One Redis connection of a node delivers its messages in order, on one thread. The hub must not block there, hence the outboxes ([0007](0007-latest-state-over-websocket.md)).

## When to choose differently

If people should see *strangers* nearby (players, drivers, scooters), the question is about a place and the channel for each cell is right. If each position must
be kept, for a taxi bill for example, write it to a log such as Kafka first and publish second.
