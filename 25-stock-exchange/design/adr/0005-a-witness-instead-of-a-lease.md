# A witness instead of a lease

## Context

Two nodes hold the same state. When the primary dies, the standby must take over in seconds. When only the line between them breaks, it must not: two primaries
would sell the same shares twice. From where the standby stands, both cases look the same: silence.

## Options

| Option | What it costs |
|---|---|
| A person decides | Safe, and minutes of standstill |
| The standby takes over after some silence | Quick, and wrong as soon as the line breaks. This is how two primaries are made |
| A lease with an end time, kept in a third place | The old primary must stop before its lease ends. That is true only if its clock is right and it is not paused between looking at the clock and sending the answer |
| Three nodes with a consensus protocol such as Raft | No single extra part, survives any one loss without a special case. Three full machines, and a leader election in the middle of the hot path |
| **A witness row that both ask, with a condition** | A small database that must be reachable at the moment of a failure |

## Decision

One row in PostgreSQL holds the *epoch* (it grows with each change of leader), the leader's name, and whether the standby is *in sync*. Three rules give safety:

1. While the row says "in sync", the primary releases no result without the standby's confirmation. So the standby has everything that anybody was ever told.
2. The primary may go on alone only after it changed the row to "not in sync". That change fails if the epoch has moved.
3. The standby may take over only by raising the epoch, and only while the row says "in sync".

Rules 2 and 3 are conditional updates of the same row. When both happen at the same moment, the database lets one succeed. There is no end time and no clock in this. A primary
that slept for ten seconds wakes up, gets no confirmation from a standby that has moved on, asks for permission to go alone, is told no, and ends itself.

Time is used only for *when to ask*: the primary asks after 1 second without confirmation, the standby after 1.5 seconds without a message. So a healthy primary normally keeps its place.

## Consequences

- The witness is not needed while both nodes run. If it is down and nothing else fails, trading goes on.
- Two failures at once stop trading: standby and witness, or primary and witness. Stopping is the right answer, because going on could be wrong.
- A primary that works alone has no safety net. If its disk is lost then, confirmed orders are lost. The alert `StandbyNotInSync` therefore wakes somebody up.
- A node that returns may hold commands that nobody confirmed. It compares epochs with the new primary, cuts its journal at the last common command, and rebuilds its state.

## When to choose differently

With three data centres and no special wish for the last microsecond, use a consensus protocol: it has no special case for "alone", and the third copy also protects data.
