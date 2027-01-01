# State diagrams

## A worker number
```mermaid
stateDiagram-v2
  [*] --> Free: row created
  Free --> Reserved: acquire, epoch + 1
  Reserved --> Reserved: renew, until moves on
  Reserved --> Free: release, until = last use + 1 ms
  Reserved --> Expired: until has passed
  Expired --> Reserved: renew by the same holder
  Expired --> Reserved: acquire by a new holder, epoch + 1
```

"Expired" is not written down anywhere. It only means that `reserved_until` is in the past. The old holder may still come back, if nobody was faster: the unchanged
epoch proves that no other process has used the number.

## The window inside a node
```mermaid
stateDiagram-v2
  [*] --> Open: worker number acquired
  Open --> Open: identifiers, renewals
  Open --> Refusing: clock behind or time used up
  Refusing --> Open: clock right again or renewal answered
  Open --> Sealed: number lost or node ends
  Refusing --> Sealed: number lost or node ends
  Sealed --> [*]
```

A sealed window never opens again; the node makes a new object for a new number. If the same object were reused, a thread that had read the old last tick could succeed with its
compare-and-set after the number was given back and taken again.

## A range
```mermaid
stateDiagram-v2
  [*] --> Requested: a fifth of the current range is left
  Requested --> Spare: database answered
  Requested --> [*]: database failed, the next caller asks again
  Spare --> Current: the range before it is used up
  Current --> [*]: used up, or lost in a crash (gap)
```
