# 0005 A read asks a majority "am I still the leader?" and writes nothing

## Context

"Who holds this lock?" must not be answered from the memory of a leader that has been replaced. It cannot know that it was: from its side, a cut network
looks like four quiet colleagues.

## Options

| Option | Answer can be old? | Cost of one read | Measured here, 64 clients |
|---|---|---|---|
| Send the read through the log | no | an entry and disk writes on a majority | about the same as a change, 5,947 a second |
| **Ask a majority with a heartbeat, then answer from memory** | no | one round of messages, shared by all reads that wait | 13,953 a second, p99 14.3 ms |
| Trust a time lease ("nobody can be elected for a second after my last heartbeat") | only if clocks run at different speeds or the process freezes after the check | none | not built |
| Answer from any node's memory | yes, by up to a heartbeat (150 ms), or without limit on a node that is cut off | none | 14,120 a second, p99 15.2 ms |

## Decision

Reads and renewals use the heartbeat round. Only one round is on its way at a time, and all requests that arrive meanwhile share the next one. A new leader also waits until its own marker entry is
committed, since before that it does not know how far its predecessor came. Whoever can live with old answers asks for `?consistency=local`.

## Consequences

- A leader that is cut off answers `outcome-unknown` and not a comfortable lie (`aDeposedLeaderDoesNotAnswerALinearizableRead`).
- Sharing must be arranged, it does not come by itself. The earlier version began a round in every turn of the loop, and under load almost every read had
  its own: 64 clients got 4,127 reads a second, *fewer* than changes, since changes are gathered by the slow disk. With one round at a time: 13,953 a second.
  A read may now wait for up to two rounds.
- On this laptop old answers from any node are *not* faster than confirmed ones: all five nodes share the same four processors, so spreading the reads adds no power. On five machines it would.
- Reads cost the leader messages, so they do not get faster with more followers. Watches and local reads do.
- An answer is right at some moment between question and arrival, and may be out of date when it is read. A read can never replace taking the lock.

## When to choose differently

With read-heavy use over long distances, where a round trip costs 80 ms, a time lease is worth its extra assumption about clocks.
