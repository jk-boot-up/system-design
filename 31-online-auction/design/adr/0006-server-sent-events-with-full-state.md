# 0006 Server-sent events that carry the complete state

## Context
Viewers want to see a new price in well under a second. There are many more viewers than bidders. Phones lose the connection, and some networks are slow.

## Options

| Option | What it costs |
|---|---|
| Ask again every second | 100,000 viewers are 100,000 requests a second, and almost all answers are "nothing new" |
| Long polling | A new request after every event, so the most work at the hottest moment |
| WebSocket | Two directions that we do not need. An own protocol for reconnecting, and proxies and security filters need special care |
| **Server-sent events** | One direction only. One open connection per viewer. Plain HTTP; the browser reconnects by itself |

And what does an event contain?

| Content | What it costs |
|---|---|
| The difference ("bid 17: +5") | A lost event breaks the picture, so there must be a store of events and a way to ask for the missing ones |
| **The complete public state** | About 250 bytes instead of 60. A lost, repeated or late event does no harm |

## Decision
`GET /v1/auctions/{id}/live` is a stream of server-sent events. Each `price` event is the complete state with its number. The hub keeps only the newest state per auction and no queue
per viewer. A viewer gets at most one event in 100 ms; what happens in between is merged. The bytes are made once and shared by all viewers.

Each viewer is one virtual thread that waits for news. That keeps the code a simple loop, and thousands of waiting threads cost little memory.

## Consequences
- A slow viewer cannot fill the memory of a node.
- After a reconnect the first event is the present state. `Last-Event-ID` is not needed.
- A viewer may never see some of the prices in between. The history has all of them.
- Bids are normal requests with a status code, a key for retries and normal limits.

## When to choose differently
WebSocket, if the client also sends many small messages (a chat beside the auction). Differences, if the state is large, such as an order book with thousands of lines.
Above some hundred thousand viewers of one item, a content delivery network with a snapshot that lives for one second is cheaper than open connections.
