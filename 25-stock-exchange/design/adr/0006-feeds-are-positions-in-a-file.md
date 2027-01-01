# Feeds are positions in a file

## Context

Many readers want the events: gateways, the history, surveillance, clearing. They read at different speeds, they restart, and none of them may miss or count an event twice.
And none may slow down the exchange.

## Options

| Option | What it costs |
|---|---|
| A queue in memory for each reader | A slow reader fills its queue. Then the exchange drops events, or drops the reader, or waits. After a restart the reader needs another way to get what it missed |
| Multicast on the local network, with a retransmission service | One packet reaches all readers at the same moment, which is also the fairest way. Needs a network that supports it, and does not exist on a laptop or in most clouds |
| A message broker | Solves storage and replay. One more system to run, one more trip through the network, and one more thing that can be down |
| **The event file itself** | Readers share the disk of the primary. A reader that is far behind reads old pages from the disk |

## Decision

Events have numbers without gaps and always 80 bytes, so event *n* is at byte 80 × (*n* − 1). A reader logs in with the number it wants. A single thread sends each reader the
next piece of the file with `transferTo`, which hands pages from the file cache to the socket without copying them into the program. What a reader costs is one number.

The gateway keeps its place in the same database transaction as the rows it writes. So after any crash it continues exactly where the tables are.

Orders of members with their own connection are answered through a short buffer in memory instead, because they expect their answer with the least delay. A member that does not
read for 4,096 reports is disconnected and can log in again.

## Consequences

- Catching up after an hour and following live are the same code.
- The history may be minutes behind without anybody noticing at the order port. The metric "next event of the projector" shows it.
- After a failover the new primary has the same events with the same numbers, because they are computed from the same commands. Readers just reconnect.
- Members see trades of others through the gateway, up to 100 ms later than the parties of the trade. A real exchange must publish to everybody at the same moment.

## When to choose differently

When there are hundreds of readers or they are other teams with their own rhythm, copy the events to a broker with one bridge and let them read there. When every
receiver must hear a price at the same microsecond, use multicast.
