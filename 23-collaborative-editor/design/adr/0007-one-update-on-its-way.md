# 0007. JSON over WebSocket, one update on its way for each editor

## Context

Typing makes several edits a second for each person. They must go out at once, in order, and come in from others at any time. On a bad line, answers take seconds.

## Options

| Option | For | What it costs |
|---|---|---|
| HTTP requests and server-sent events | Ordinary infrastructure | A request with all its headers for each key; two channels whose order must be brought together |
| WebSocket, send every edit at once | Lowest delay | On a slow line dozens of messages are on their way; after a break it is unclear which arrived |
| WebSocket, collect for a fixed time | Few messages | Always slow, also on a good line |
| WebSocket, one update on its way, the rest waits for the receipt | Fast on a good line, large updates on a slow one, never more than one open question | Others see an edit up to one round trip later |

For the form: JSON can be read in the browser's tools and needs no code. Binary would be smaller. A key press is about 50 bytes as JSON and 13 in the stored binary form, but both travel in one TCP packet with at least 40 bytes of headers.

## Decision

WebSocket with JSON, edits as short arrays. One update on its way. What is typed meanwhile is joined: ten letters become one insert of ten letters.

## Consequences

- The protocol adapts by itself. With 20 ms to the server nearly every key is its own update; with one second, one update carries a whole phrase.
- At most one update for each editor is in doubt after a break.
- The binary form is used in the database, where size counts for years.
- Opening a large document sends a large JSON text. Compression of WebSocket messages would help there, but it is switched off, because it costs far more than it saves for the many messages of 100 bytes: in the first load test it made half of all garbage. Beyond a few megabytes a binary form would be worth the second decoder.

## When to choose differently

For drawing or games, where many small changes a second matter more than each single one, send at a fixed rate and drop what is outdated. If mobile data is expensive, use the binary form on the wire as well.
