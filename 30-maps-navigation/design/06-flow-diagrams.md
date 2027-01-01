# Flows

## New weights, from the bottom up

```mermaid
flowchart TD
  A[Give every road its time] --> B[Take the least important junction v]
  B --> C{Two neighbours u and w above v?}
  C -->|yes| D[Is u to v to w shorter than the arc u to w?]
  D -->|yes| E[Take that time, remember v as the middle]
  D -->|no| C2[Next pair]
  E --> C2 --> C
  C -->|no more| F{v was the last?}
  F -->|no| B
  F -->|yes| G[Swap the snapshot]
```

When v is reached, all triangles below its arcs are done, so its arcs are final. This order is what makes one pass enough.

## A climb with an early end

```mermaid
flowchart TD
  A[Both climbs at their starts] --> B[Move the climb that stands lower]
  B --> C{Do both stand on the same junction?}
  C -->|yes| D[Sum of both times: better than the best?]
  D --> E[Remember the best]
  C -->|no| F
  E --> F{Already farther than the best way?}
  F -->|yes| G[Pass without looking at its arcs]
  F -->|no| H[Improve the higher neighbours]
  G --> I{Both at the root?}
  H --> I
  I -->|no| B
  I -->|yes| J[Unpack the best way]
```

## What a position goes through

```mermaid
flowchart TD
  A[Position] --> B{Time within the last 10 min and at most 10 s ahead?}
  B -->|no| X[Counted as wrong time, dropped]
  B -->|yes| C{Newer than the last one of this vehicle?}
  C -->|no| Y[Repeated or late, dropped]
  C -->|yes| D{Reachable at 60 m/s?}
  D -->|no| Z[Impossible, dropped]
  D -->|yes| E{More than 30 s since the last?}
  E -->|yes| F[Begin a new series]
  E -->|no| G[Add to the window]
  F --> G
  G --> H{Nine positions?}
  H -->|yes| I[Match, report all but the newest two]
  H -->|no| W[Wait]
```

## Which speed counts for a road

```mermaid
flowchart TD
  A[Road] --> B{Closed?}
  B -->|yes| C[Cannot be used]
  B -->|no| D{Measured by two vehicles within 15 min?}
  D -->|no| E[Usual speed of this hour]
  D -->|yes| F["Trust = n / (n + 1), halved every 5 min"]
  F --> G[Trust × measured + rest × usual]
```
