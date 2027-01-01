# Match first, tell later

## Context

A forced write takes far longer than matching. On this machine one takes {{FORCE}} at the median, while sequencing and matching one command takes {{MATCH}}. If the engine
thread waited for the disk after each command, the exchange would handle a few hundred orders a second.

But a member may never hear "accepted" for an order that a crash can still erase.

## Options

| Option | What it costs |
|---|---|
| Write and force, then match, one by one | One forced write for each command: at {{FORCE}} about {{ONEBYONE}} commands a second |
| Collect a batch, force it, then match it | The disk sets the rhythm of matching. The engine stands still during each force |
| **Match at once, hold the results back** | State runs ahead of the disk. Results need a gate, and a crash may erase matches that nobody heard of |
| Do not force at all, trust the standby's memory | Fastest. If both machines lose power at once, confirmed orders are gone |

## Decision

The engine thread applies each command at once and passes it to the journal thread through a ring. The journal thread takes everything that is there, up to 1,024
commands, writes it in one piece and forces it. While the disk works, the next batch collects. This is group commit: the slower the disk, the larger the batches.

Events wait in another ring. The publisher thread releases an event only when its command number is at most the **commit number**: the smaller of "forced on this disk" and
"confirmed by the standby". The standby confirms after its own forced write. Both disks work at the same time, because the standby reads the journal file as soon as it is
written, before it is forced.

If the process dies, commands behind the commit number may or may not survive. Nobody was told about them, so both outcomes are honest.

## Consequences

- Throughput no longer depends on how long a force takes; latency does. An order waits for at least one forced write on two machines and one trip between them.
- All stages are joined by rings of fixed size. When the disk stops, the rings fill, the network thread stops reading, and TCP slows down the members. Nothing is dropped.
- The state in memory may be ahead of what is confirmed. So nothing may read the engine's state from outside; readers get events, and only released ones.

## When to choose differently

If orders are few and large, force each one alone: it is simpler, and a batch would have one entry anyway. If two power supplies and two buildings are thought safe
enough, confirm when the standby has the command in memory; that removes the disk from the latency and leaves only the network.
