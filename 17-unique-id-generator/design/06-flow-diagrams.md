# Flow diagrams

## The decision inside the generator
```mermaid
flowchart TD
  A[take count ticks] --> B["read last tick,<br/>then the clock"]
  B --> C{sealed?}
  C -- yes --> X1[refuse: no worker]
  C -- no --> D["first = max(last + 1, now)<br/>end = first + count - 1"]
  D --> E{"end more than 50 ms<br/>ahead of the clock?"}
  E -- yes --> F{"wait of up to<br/>100 ms enough?"}
  F -- yes --> G[sleep] --> A
  F -- no --> X2[refuse: clock behind,<br/>retry after n ms]
  E -- no --> H{"end before<br/>reserved until?"}
  H -- no --> X3[refuse: window ended]
  H -- yes --> I{compare-and-set<br/>last := end}
  I -- lost --> B
  I -- won --> J[identifiers first to end]
```

Three different troubles are handled by the same line, `max(last + 1, now)`: two calls in one millisecond, a full sequence, and a clock that went back.
The order of the checks matters little; what matters is that both lie before the compare-and-set, and that a refused call changes nothing. So a clock that was wrong
for a moment leaves no trace.

## What the lease keeper does every ten seconds
```mermaid
flowchart TD
  A[tick] --> B{window open?}
  B -- no --> C[acquire the number that rested longest]
  C --> D{one free?}
  D -- yes --> E["open window from old until,<br/>after our own last use"]
  D -- no --> Z[try again at the next tick]
  B -- yes --> F[renew if the epoch is ours]
  F --> G{answer}
  G -- new end --> H[move the end of the window]
  G -- not ours any more --> I[seal the window] --> C
  G -- no answer --> Z
```

"No answer" needs no special care. Either the database did not get the message, then nothing has changed; or it did, then more time is reserved than we know, and it is
wasted.

## Which kind should a caller choose?
```mermaid
flowchart TD
  A[I need a name for an object] --> B{Will people<br/>read it out?}
  B -- yes --> C{Gaps allowed?}
  C -- yes --> D[number series]
  C -- no --> E[counter row in your own<br/>transaction, not this system]
  B -- no --> F{Made offline or merged<br/>with foreign data?}
  F -- yes --> G[UUID version 7]
  F -- no --> H[Snowflake]
  H --> I{Do strangers<br/>see it?}
  I -- yes --> J[show the public code]
```
