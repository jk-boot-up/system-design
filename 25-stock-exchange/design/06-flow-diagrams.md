# Flows

## What happens to a new order

```mermaid
flowchart TD
  A[new order] --> B{form is right?}
  B -- no --> R1[refused: BAD_REQUEST, UNKNOWN_SYMBOL, TOO_LARGE]
  B -- yes --> C{client order id seen?}
  C -- yes --> R2[the earlier outcome again]
  C -- no --> D{halted? outside the band? too valuable?}
  D -- yes --> R3[refused and remembered]
  D -- no --> E{post-only that would trade, or fill-or-kill that cannot?}
  E -- yes --> R3
  E -- no --> F{money or shares free?}
  F -- no --> R3
  F -- yes --> G[reserve, ACCEPTED]
  G --> H{best price of the other side within my limit?}
  H -- no --> K{may it rest?}
  H -- yes --> I{oldest order there is my own?}
  I -- yes --> X[cancel my remainder: SELF_TRADE]
  I -- no --> T[trade the smaller quantity, settle]
  T --> V{moved more than 20% in this window?}
  V -- yes --> Y[HALTED, cancel my remainder]
  V -- no --> Z{anything left?}
  Z -- yes --> H
  Z -- no --> DONE[finished]
  K -- yes --> L[append to the level]
  K -- no --> N[cancel the remainder: NOT_FILLED]
```

The form is checked before the memory of repeats, because an order without a usable account or number cannot be remembered. All later refusals are remembered.

## Is an event visible?

```mermaid
flowchart TD
  A[event of command n] --> B{n forced on my disk?}
  B -- no --> W[wait]
  B -- yes --> C{does the witness row count the standby as in sync?}
  C -- no --> V[visible]
  C -- yes --> D{standby confirmed n?}
  D -- yes --> V
  D -- no --> E{silent for more than 1 s?}
  E -- no --> W
  E -- yes --> F[ask the witness: may I go alone?]
  F -- yes --> V
  F -- no, another epoch --> S[stop at once]
  F -- no answer --> W
```

## Starting a node

```mermaid
flowchart TD
  A[start] --> B[newest whole snapshot]
  B --> C{journal after it in order?}
  C -- broken end --> D[cut it off]
  C -- broken middle --> X[stop, call a person]
  C -- yes --> E[replay]
  D --> E
  E --> F{witness row?}
  F -- none, and my journal is empty --> G[claim it, lead with epoch 1]
  F -- none, but I have a history --> X
  F -- another leads --> H[follow]
  F -- I lead --> I{is this disk new?}
  I -- yes --> H
  I -- no --> J[lead, but keep the doors shut until the whole journal is committed]
```

"Is this disk new?" looks strange and matters. A node with a replaced disk would read its own name in the row, open with an empty book, and tell the standby to cut its journal to nothing.
