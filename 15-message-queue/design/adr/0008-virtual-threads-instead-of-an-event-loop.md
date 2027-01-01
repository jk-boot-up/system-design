# 0008 Virtual threads instead of an event loop

## Context

A broker has thousands of connections, most of them waiting: consumers for messages, producers for followers. Each needs framing, limits and answers in order.

## Options

| Option | What it gives | What it costs |
|---|---|---|
| A network framework with an event loop (Netty) | few threads, mature buffers, TLS | callbacks; nothing may block, so file access needs its own threads; a large dependency in the center of the system |
| `Selector` by hand | no dependency | a state machine for half-read frames and half-written files |
| One ordinary thread per connection | straight code | about 1 MB of stack each: 5,000 connections are 5 GB of reserved memory |
| **Blocking channels, two virtual threads per connection** | straight code; a waiting connection costs a few kilobytes | file access holds the carrier thread for its duration; young technology |

## Decision

One virtual thread reads requests and starts them, one writes the answers in order. Between them is a queue of 64 open answers. Long waits are ordinary waits: a fetch sleeps on a condition.

Order comes for free: requests of a connection are appended in the order they arrive, because one thread appends them. And when the queue is full the reader stops, the TCP window closes, and the client slows down. Nobody had to write that.

Threads that always have work (heartbeat, housekeeping, one fetcher per neighbour) are ordinary threads.

## Consequences

- No thread that touches a file may ever be interrupted: Java would close the file for everybody. Everything here stops by a flag and by closing sockets.
- `transferTo` can return zero when the socket is full. Then one small ordinary write takes over, which waits properly.
- A disk that stalls blocks the carrier threads, one per processor, and with them all connections. With an event loop and a pool for files only the file operations would wait. Here a stalled disk is a reason to lose leadership anyway.

## When to choose differently

With TLS inside the process, or with a protocol that already exists as a library (HTTP/2, gRPC), take Netty: that is where its years of work are.
