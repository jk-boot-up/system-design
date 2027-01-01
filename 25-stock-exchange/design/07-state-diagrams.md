# States

## An order

```mermaid
stateDiagram-v2
  [*] --> Refused: a rule says no
  [*] --> Open: ACCEPTED and something rests
  [*] --> Filled: traded at once
  [*] --> Cancelled: IOC or MARKET remainder, own order met, halt
  Open --> Open: partly filled, or replaced
  Open --> Filled: last share traded
  Open --> Cancelled: by its owner
  Filled --> [*]
  Cancelled --> [*]
  Refused --> [*]
```

`Filled` and `Cancelled` are final. There is no state "pending": a member either has no answer yet, or a final answer about what happened at that moment. A cancel that
arrives after the last fill is refused with `UNKNOWN_ORDER`; the gateway then answers with the filled order from the history.

## A node

```mermaid
stateDiagram-v2
  [*] --> STARTING: load and replay
  STARTING --> STANDBY: somebody else leads
  STARTING --> PRIMARY_CLOSED: I lead
  STANDBY --> PRIMARY_CLOSED: silence, and the witness says yes
  PRIMARY_CLOSED --> PRIMARY: the whole journal is committed
  PRIMARY --> FAILED: another epoch exists, or the disk fails
  STANDBY --> FAILED: digest differs, or the disk fails
  FAILED --> [*]: the process ends and is started again
```

There is no arrow from `PRIMARY` back to `STANDBY`. A node that lost its place has state in memory that may contain commands nobody confirmed. Ending the process and reading the disk again
is the same code as any other start, so it is well tested.

## The seat at the witness

```mermaid
stateDiagram-v2
  [*] --> Alone: first node claims epoch 1
  Alone --> InSync: standby has everything
  InSync --> Alone: leader goes on alone, same epoch
  InSync --> Alone: standby takes over, epoch + 1
```

## An instrument

```mermaid
stateDiagram-v2
  [*] --> Trading
  Trading --> Halted: operator, or more than 20% in 60 s
  Halted --> Trading: operator resumes, new window begins
```
