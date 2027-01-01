# 0007: The latest state over a WebSocket, not every message

Status: accepted

## Context

Phones send positions and receive those of friends. Mobile connections stall for seconds in lifts and tunnels. A server that queues messages for a stalled phone runs out of
memory: 40 friends moving once a second produce 40 × 200 bytes = 8 KB a second; 50,000 stalled phones on a node for a minute would hold 24 GB.

## Options

| Option | What it costs |
|---|---|
| Polling every few seconds | Simple and works everywhere; most answers say "nothing new", and radio use drains the battery |
| Server-sent events down, requests up | Good for one direction; each position would be a request of its own with some 500 bytes of headers for 60 bytes of content |
| **WebSocket** | One connection for both directions; needs state on the node, draining at a restart, and care at proxies |
| MQTT | Made for this and good on bad networks; a broker of its own, and the rules about friends would have to live in it |

For a slow receiver: keep everything (memory), drop the oldest (may lose the only "went away"), close the connection (the phone comes back into the same tunnel), or
**keep the newest for each friend**.

## Decision

A WebSocket, and an `Outbox` that holds at most one waiting message for each friend. A new one replaces the waiting one. This is only right because every message is a
statement ("Mara is near, here" or "Mara is not near") and not a step ("Mara came 20 m closer"): the newest one alone gives the same picture as all of them.
`ViewerTest.applyingOnlyTheNewestSightOfEachFriendGivesTheSamePictureAsApplyingAll` checks that with 5,000 random movements.

Each connection has its own virtual thread for writing, so a slow phone holds up nobody else.

## Consequences

- The memory for a stalled phone is bounded by its friends: 40 × 200 bytes = 8 KB, for a minute or an hour.
- A stopping node closes each connection with code 1012. The app must reconnect after a *random* wait; otherwise 50,000 phones hit the other nodes in one second.
- The token is sent in the first message and not in the address, because addresses are written to the logs of proxies. A connection that says nothing for 5 seconds is closed.
- The server counts replaced messages (`friends.sights.conflated`): a rise means that receivers or nodes are too slow.

## When to choose differently

Chat messages must all arrive: there a queue on disk and acknowledgements are needed. If only the server talks, server-sent events are simpler and pass every proxy.
