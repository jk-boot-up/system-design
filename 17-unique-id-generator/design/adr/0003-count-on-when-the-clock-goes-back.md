# 0003 When the clock goes back, count on; when it goes far back, refuse

## Context
Wall clocks go back. The time service corrects a fast clock, an administrator sets it, a virtual machine is restored from a snapshot. A generator that
simply reads the clock would repeat milliseconds that it has used.

## Options
| Option | What it costs |
|---|---|
| Refuse until the clock has caught up | One bad correction of 5 ms means 5 ms of errors on every node, many times a day |
| Wait until the clock has caught up | Invisible for 5 ms; for five seconds, every caller of the node hangs and connections pile up |
| Keep one bit of the layout as "clock generation" and flip it | Half of the lifetime or half of the workers for a rare event; the second step back within a short time is not covered |
| Use a clock that never goes back (`System.nanoTime`) from the start value | Cannot go back while the process lives, but drifts away from real time for ever, and after a restart the problem returns |
| **Go on counting from the last identifier, but only up to a drift budget** | The time inside an identifier may be up to 50 ms ahead of the clock |

## Decision
The generator keeps one number, the last *tick*: `milliseconds × 4096 + sequence`. The next tick is the larger of "last tick + 1" and "now". This one line
handles a clock that stands still, a small step back and a full sequence, because an overflow of the sequence is just a carry into the milliseconds.
Identifier time may be at most 50 ms ahead of the clock. If it would be more, the caller waits for up to 100 ms, and then gets an error with the time to wait.

## Consequences
- A burst may use the budget too: 51 milliseconds of 4096, so 208,896 identifiers at once from one node, before anyone waits.
- A step back of five seconds makes a node answer 503 for 4.95 seconds. The caller goes to another node. The metric `ids.clock.offset.ms` shows the cause.
- UUID version 7 has no budget here: its uniqueness rests on 62 random bits, so it always answers, with a time that may be too late.
- A step back while the process is *not* running is caught by the reserved window (decision 0001): the new process starts where the old one ended.

## When to choose differently
If there is only one node, waiting is better than refusing, because there is no other node to ask. If the infrastructure guarantees that clocks are only
slowed down and never set back, the budget can be 5 ms, and it only serves bursts.
