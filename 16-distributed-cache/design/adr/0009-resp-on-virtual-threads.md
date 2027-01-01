# 0009 Redis protocol on plain JDK
**Accepted.**

## Context
The node needs a protocol and a server. The protocol decides which tools can talk to it; the server decides how readable the code is and how many connections it can hold.

## Options
| Option | What it gives | What it costs |
|---|---|---|
| HTTP with JSON | Any tool | Several hundred bytes of headers around a value of 400; bytes need base64 |
| gRPC | Typed, with streams, for many languages | Generated code and a stack that is larger than the node itself; batching is hidden |
| Own binary format | A few bytes less per message | No tool knows it. Every measurement needs a program of our own |
| RESP2, the Redis protocol (chosen) | `redis-cli` and `redis-benchmark` work; values are raw bytes; a parser is 100 lines | Lengths as text; the commands must not pretend to be Redis |

| Server | What it gives | What it costs |
|---|---|---|
| Netty | Highest throughput, few threads | Callbacks and buffers that are counted by hand |
| One virtual thread per connection (chosen) | Code that reads from top to bottom; no dependency | Two buffers of 16 kB per connection: 1,000 connections are 32 MB |

## Decision
RESP2 with a small set of commands, plus our own (`GETL`, `SETL`, `LEASE`, `GETR`, `GOSSIP`, `REPL`). One virtual thread per connection on the plain JDK. The node has no dependency at runtime except our own client library.

Replies are written to the network only when no more commands are waiting in the buffer, so a pipeline of 16 commands costs one write. The client shares a connection between callers in the same way.

## Consequences
- `RedisClientIT` checks the protocol with the official tools, so our client and our server cannot share a mistake.
- `./run.sh yardstick` measures one node beside Redis with the same processors, memory and tool. Document 14 has the numbers.
- An unknown command is refused with an error. Clients that expect all of Redis, such as cluster-aware libraries, do not work, because the map has another form.

## When to choose differently
Ten thousand connections per node: an event loop. Many languages and typed messages between teams: gRPC. If all you need is a cache in production, use Redis or Valkey; this node exists to show what is inside.
