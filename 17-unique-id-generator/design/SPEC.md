# Specification

## The problem
Many processes create rows, messages, files and orders at the same time. Each needs a name that no other object has, now or later. One database with an
auto-increment column solves that until there are several databases, or until the round trip to it is the slowest part of the work. This system gives out
such names from many nodes, without asking anybody at the moment of creation.

## Terms
| Term | Meaning |
|---|---|
| Identifier | A name for one object; here a 64-bit number or a 128-bit UUID (universally unique identifier) |
| Snowflake | The common name for a 64-bit identifier made of time, worker number and a counter |
| Tick | Milliseconds and counter glued into one number: `milliseconds × 4096 + sequence` |
| Worker number | 0 to 1023; tells apart the processes that count in the same millisecond |
| Window | The identifier time, from and until, for which a process may use its worker number |
| Epoch | Here two things: the zero of our time (1 January 2026), and a counter in a lease row that grows with every new holder |
| Series | A named sequence of small numbers, such as `orders` |

## What it must do
1. **Snowflake identifiers**: 64 bits, positive, ordered by time, 1 to 5000 in one call.
2. **UUID version 7**: 128 bits, ordered by time, without any coordination.
3. **Number series**: small numbers from a named series, with gaps allowed, that begin at a chosen value.
4. **Public codes**: a reversible form of an identifier that hides its time and its neighbours.
5. **Explain** an identifier (time, worker, sequence), and give the lowest identifier of a moment, so "since ten o'clock" becomes a range on the key.
6. **Report** the state of a node: worker number, window, clock offset, stock of numbers.

## What it promises
| Property | Promise | What it rests on |
|---|---|---|
| Unique | No identifier is given out twice, whatever clocks do and whenever processes freeze, die or restart | Window written before use; the database does not forget a confirmed write |
| Ordered in one node | Later calls get larger identifiers, also after a change of the worker number | One atomic number for time and sequence |
| Ordered across nodes | Only as well as the clocks of the nodes agree, plus up to 50 ms of drift budget | Time service on the machines |
| Gapless | **Not promised**, for any kind | |
| Unguessable | Only UUID (62 random bits) and, for strangers without the key, public codes | Strong random source; secret key |
| Available | A node works without the database until its window ends; UUIDs always | Window of 60 seconds |

Uniqueness comes before availability: when a node cannot prove that an identifier is new, it answers 503.

## Limits
| Quantity | Value |
|---|---|
| Identifiers for one node and millisecond | 4096; a burst may borrow 50 ms from the future |
| Processes at the same time | 1024 |
| Lifetime of the layout | until 7 September 2095 |
| Batch | 5000 |
| Length of a public code | 14 characters |
| Memory of a node | 320 MB in the local stack |

## Targets
| Target | Value |
|---|---|
| Availability of identifiers across the service | 99.99 % in a month |
| 99th percentile of a call for 100 identifiers, inside one data centre | 5 ms |
| Duplicates | 0; one duplicate is an incident, not a statistic |

## Not included
- Numbers without gaps, as for invoices; [decision 0005](adr/0005-number-series-from-two-ranges.md) says where they belong.
- Content hashes, where equal content shall get an equal name. That is a different question with a different answer.
- Several regions. The design for it is in [capacity](14-capacity-and-performance.md); it cannot be run on one computer.
- Client libraries for other languages. The package `core` has no framework in it and can be used as a library from Java.

## How a call is safe to repeat
A caller that got no answer simply asks again and gets different identifiers; the lost ones become a gap. Storing answers under an idempotency key would cost a
database write for each call, to save numbers of which 4096 become available every millisecond. The caller must fix the identifier **before** it writes its own
row and use the same one when it repeats *that* write: then the primary key makes the insert idempotent. Creating a series can be repeated as well; the second call
changes nothing and answers 200 instead of 201.

## How we know it works
Each promise has a test that fails when it is broken:

| Promise | Test |
|---|---|
| Unique among threads | `eightThreadsNeverGetTheSameIdentifierAndEachSeesThemGrow` |
| Unique among nodes under faults | `ClusterSimulationTest`, twelve seeds, with a control run that must fail |
| Nothing after giving a number back | `sealingReportsTheLastUseAndNothingFollowsIt` |
| Ordered when the clock goes back | `aSmallStepBackIsAbsorbedAndOrderIsKept` |
| Works without the database | `ServiceIT`, which freezes a real PostgreSQL |
