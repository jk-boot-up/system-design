# One door and one turn each

## Context

"First come, first served" is the promise of an exchange. But who is first, when two orders arrive on two cables in the same microsecond? There has to be one place where
parallel becomes sequential, and everybody has to reach it under the same conditions. Also, somebody will send a hundred thousand orders at once.

## Options

| Option | What it costs |
|---|---|
| A thread for each connection | The scheduler of the operating system decides who is first. A member with ten connections gets ten times the chances |
| Sort by the time stamp of the member | Members would write earlier times. Their clocks differ anyway |
| Sort by the arrival time at the network card | The fairest, when the cards of all entry points share a very exact clock. The exchange must then wait a moment for late packets before it can be sure of the order |
| **One network thread that visits connections in turns** | The order inside one round depends on the order in which the selector lists connections. One thread is the limit for reading |

## Decision

A single thread reads all connections. In each round it takes at most 32 commands from one connection and then goes on to the next. Commands get their place by a ticket in the
door ring. The ticket is the moment that counts, and the sequence number follows it.

The money check is made after the door, in the same thread as matching. If it were made before, two orders of one account could pass the check at the same moment, and
both would spend the same money.

The test `aFloodOfOneMemberDoesNotPushAnotherToTheEndOfTheQueue` sends 60,000 orders from one member and one from another, and shows that the single order does not wait for the flood.

## Consequences

- A flood delays its sender first: its own bytes wait in its own TCP buffer.
- The difference between two members in the same round is at most 32 commands for each connection before them, a few dozen microseconds.
- A member can still open more connections under more accounts. A limit of messages per second and per firm belongs in the contract and in front of the door; it is not built here.

## When to choose differently

When members pay for nearness and measure in nanoseconds, order by hardware arrival times. When speed itself is not wanted, collect all orders for a short while,
say 100 ms, and match them together at one price: inside such an auction nobody gains anything by being faster.
