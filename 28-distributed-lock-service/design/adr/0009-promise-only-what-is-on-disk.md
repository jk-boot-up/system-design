# 0009 Nothing is promised before the disk has it, and a damaged log stops the node

## Context

In Raft a vote and a confirmation are promises for ever. A node that forgets one can make two leaders, or lose a lock that was already granted.
Operating systems keep written data in memory for up to half a minute unless they are told to `fsync`.

## Options

| Option | Good | Cost |
|---|---|---|
| Never call `fsync`, trust that five machines do not lose power together | Fastest | They do, when they share a room or a faulty update. In the simulator such disks broke a rule in 37 of 40 histories |
| `fsync` once per command | Simple | two of three writes take under 1 ms here and one of thirty more than 2 ms, so about 1,000 commands a second at best, for all clients together |
| **`fsync` once per turn of the loop, before any answer leaves** | Correct, and the cost is shared | Each command waits for one write |

For a record that fails its checksum when the node starts:

| Where | Meaning | What happens |
|---|---|---|
| The last record of the file | The process died while writing; nobody was told | Cut it off and go on |
| A record with others behind it | The disk changed data that may have been confirmed | Refuse to start; a person decides |

## Decision

As marked. A failed `fsync` also ends the process: the system may have thrown the data away and would report success next time.

## Consequences

- Losing one node is harmless, so stopping is the cheap answer. A node with a wrong memory would not be harmless.
- Local numbers depend on what the disk of the Docker machine calls "written". A cloud disk usually needs 1 to 5 ms, a local solid-state disk less.

## When to choose differently

If every machine has memory that survives a power cut, `fsync` can be left out. If losing locks in a room-wide power cut is acceptable, one Redis is
simpler than five nodes that are only fast because they forget.
