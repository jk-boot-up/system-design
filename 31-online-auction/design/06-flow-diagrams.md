# 06 Flow diagrams

## What happens to a bid

```mermaid
flowchart TD
  A[Bid arrives] --> B{Token, key and amount valid?}
  B -->|no| B1[400 or 401]
  B -->|yes| C{Hopeless for the last known state?}
  C -->|yes| C1{Key belongs to a saved bid?}
  C1 -->|yes| R[200, the first answer]
  C1 -->|no| X[409 with code and minimum]
  C -->|no or unknown| D{Mailbox full?}
  D -->|yes| D1[503 BUSY]
  D -->|no| E[Wait in the mailbox]
  E --> F[Lock the row, read the clock]
  F --> G{Time over and still OPEN?}
  G -->|yes| G1[End the auction here] --> H
  G -->|no| H{Key known?}
  H -->|same amount| R
  H -->|other amount| K[422 KEY_REUSED]
  H -->|no| I{What do the rules say?}
  I -->|refused| X
  I -->|accepted| S[Save bids, row, notices, COMMIT]
  S -->|fails or unclear| U[503 OUTCOME_UNKNOWN]
  S --> T[201, then tell the viewers]
```

## What the rules decide

```mermaid
flowchart TD
  A[Bid with maximum M] --> B{Open, started, not over?}
  B -->|no| N[Refused]
  B -->|yes| C{By the leader?}
  C -->|yes| D{M above own maximum?}
  D -->|no| N
  D -->|yes| D1[Raise the maximum<br/>price and end stay]
  C -->|no| E{M at least the minimum?}
  E -->|no| N
  E -->|yes| F{M above the leader's maximum?}
  F -->|yes| F1[New leader pays the old maximum<br/>plus one step, at most M]
  F -->|no| F2[Leader stays and pays M<br/>plus one step, at most the own maximum]
  F1 --> G{Reserve reached?}
  F2 --> G
  D1 --> G
  G -->|yes| G1[Price is at least the reserve]
  G -->|no| H[Price stays as computed]
  G1 --> I[Bid by a rival with less than 30 s left?<br/>Then the end is now plus 30 s]
  H --> I
```

The second picture is `BidRules.place`, line by line. It has no access to a clock, a database or a lock, so a test can try hundreds of thousands of cases in a second.
