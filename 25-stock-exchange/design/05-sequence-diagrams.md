# Sequences

## An order that trades at once

```mermaid
sequenceDiagram
  participant M as Member
  participant G as Gateway
  participant E as Primary: engine thread
  participant J as Primary: journal thread
  participant S as Standby
  participant P as Primary: publisher
  M->>G: POST /orders (clientOrderId 7)
  G->>E: 64 bytes, ticket in the door ring
  Note over E: number 41, time, risk, match
  E->>J: command 41
  E->>P: events of 41 (held back)
  par both disks at the same time
    J->>J: write and force
  and
    J->>S: same 64 bytes
    S->>S: write and force
    S-->>P: confirmed up to 41
  end
  Note over P: commit number is now 41
  P->>G: events 118 to 122 through the feed
  G-->>M: 201, FILLED, prices of the fills
```

Matching ends long before the two forced writes. That is why other orders are not held up by this one.

## The answer is lost, the member repeats

```mermaid
sequenceDiagram
  participant M as Member
  participant G as Gateway
  participant E as Engine
  M->>G: POST /orders (clientOrderId 7)
  G->>E: new order
  E-->>G: accepted as order 41
  G--xM: the line breaks
  M->>G: POST /orders (clientOrderId 7) again
  G->>E: new order
  Note over E: account and number 7 are in the window
  E-->>G: repeated, order 41
  G->>G: wait until the history has this event, read order 41
  G-->>M: 200, order 41, repeated true
```

## The primary dies

```mermaid
sequenceDiagram
  participant G as Gateway
  participant A as engine-a (epoch 1)
  participant W as Witness row
  participant B as engine-b
  G->>A: order
  Note over A: killed
  G->>G: connection closed, order stays in the list
  Note over B: no message for 1.5 s
  B->>W: read: epoch 1, a leads, in sync
  B->>W: if epoch is 1 and in sync: epoch 2, b leads, not in sync
  W-->>B: done
  Note over B: state is already in memory, open the door
  G->>A: login
  A--xG: nobody there
  G->>B: login
  B-->>G: welcome, epoch 2
  G->>B: feed from the next wanted event, and the order again
  B-->>G: accepted
```

If engine-a had already stored the order and passed it on, the repeat is recognised. If not, it is a new order. Both are right.

## Only the line between the nodes breaks

```mermaid
sequenceDiagram
  participant A as engine-a (epoch 1)
  participant W as Witness row
  participant B as engine-b
  A-xB: commands do not arrive
  Note over A: results wait, 1 s without confirmation
  A->>W: if epoch is 1 and a leads: not in sync
  W-->>A: done
  Note over A: results no longer wait for the standby
  Note over B: 1.5 s of silence
  B->>W: read
  W-->>B: epoch 1, a leads, not in sync
  Note over B: I may lack something. I stay standby
```

If the two updates arrive in the other order, engine-b leads and engine-a is refused; then engine-a ends itself. The row allows no third result.

## The old primary returns with too much

```mermaid
sequenceDiagram
  participant A as engine-a (has commands up to 1203, epoch 1)
  participant B as engine-b (primary, epoch 2 from 1203 on)
  A->>A: load snapshot, replay the journal
  A->>B: I have 1203 commands, the last one from epoch 1
  Note over B: my last command of epoch 1 is 1202
  B-->>A: forget everything after 1202
  A->>A: cut the journal, drop later snapshots, rebuild the state
  A->>B: I have 1202
  B-->>A: digest at 1024, then 1203, 1204, …
  A-->>B: confirmed
  B->>B: wait for confirmations from now on
  Note over B: then tell the witness: in sync
```

Command 1203 of engine-a was never confirmed to anybody, since nothing had confirmed it. Its sender got no answer and repeats it.
