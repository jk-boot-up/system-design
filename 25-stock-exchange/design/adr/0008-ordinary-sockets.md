# Ordinary sockets

## Context

The way of a packet through the operating system takes time: an interrupt, the network stack, a copy into the program, and waking a sleeping thread. Exchanges
that compete on speed go around all of that ("kernel bypass"): the network card writes packets straight into the memory of the program, which looks for them in an endless loop.

## Options

| Option | What it costs |
|---|---|
| **TCP through Java's `SocketChannel`** | Some 10 to 50 µs for each direction between two processes, with outliers when a thread has to be woken |
| The same, with threads that never sleep | Removes the waking. Every such thread burns one core at 100%, also at night |
| User-space networking (DPDK, Onload and others) | About 1 to 5 µs for each direction. Special network cards, a core for each queue, own handling of lost packets, and a harder life for everybody who has to find faults |
| Matching in programmable hardware | Below 1 µs. Other people, other tools, and months for each change |

The times in this table are orders of magnitude from general knowledge, not measured here; this laptop has no such card.

## Decision

Ordinary sockets, and a switch between waiting politely and spinning (`IDLE=spin`). The reason is in the numbers: an order here takes {{CALM50}} at the median from the planned
sending time to the answer, and nearly all of it is two forced writes. Saving 30 µs in the network would not be visible.

The order in which to make an exchange faster is therefore: the disk (a log device with its own power supply, or confirmation from the standby's memory), then the
sleeping threads, then the network, and at last the matching, which takes {{MATCH}}.

## Consequences

- The system runs on any laptop and in any container.
- Records have a fixed size and need no parsing, so another transport could carry the same 64 bytes. Only `OrderServer` would change.
- The local figures say nothing about what special hardware reaches, and the documents do not claim it.

## When to choose differently

When members choose the exchange by its reaction time, and the disk is already out of the way. Then measure where the time goes, with time stamps from the
network card, and change one layer at a time.
