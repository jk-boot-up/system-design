# 0003 The client finds the node
**Accepted.**

## Context
A request needs the node that owns its key. A cache answers in a fraction of a millisecond, so the network is the largest part of the price, and each extra hop shows.

## Options
| Option | What it gives | What it costs |
|---|---|---|
| The client computes the owner (chosen) | One trip. Nothing between client and node that can be full or down | A library with ring, map and failover in every application, in every language |
| A proxy in front of the nodes | Any simple client works; the logic is upgraded in one place | A second trip for each request, and machines for the proxies: at one million requests of 600 bytes per second about 5 Gbit/s in and again out |
| Any node, which passes the request on | Simple clients | With 24 nodes, 23 of 24 requests go to the wrong one: two trips and double the work on the nodes |
| A sidecar beside each application | Any language, no shared proxy | One more process per pod, and still a hop, though a local one |

## Decision
The client holds the cluster map and computes the owner. It asks a random node for the map twice per second. A node that gets a request for a key that it does not own answers `MOVED` with its epoch, and the client fetches the newer map and asks again, three times at most.

## Consequences
- The client may be behind for as long as half a second. That costs a second trip, never a wrong answer, because the node checks the owner itself.
- Every client needs a connection to every node: 100 application pods with 2 connections each are 200 connections per node. Up to 1,000 are allowed.
- The library also is the right place for timeouts, the circuit breaker, single-flight and the near cache. A proxy could not offer the near cache at all.
- The ring and the protocol are one library that the node uses too. A client in another language would have to copy them exactly.

## When to choose differently
Many languages, or clients that you do not control: a proxy. Thousands of application processes: a proxy too, because the connections alone (thousands × nodes) become the load.
