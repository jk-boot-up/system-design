# States

## A segment

```mermaid
stateDiagram-v2
  [*] --> InMemory: refresh or merge
  InMemory --> OnDisk: commit
  InMemory --> Replaced: merged before the commit
  OnDisk --> Replaced: merged into a larger one
  Replaced --> [*]: next commit deletes the file
  note right of OnDisk: pages in it can only be marked as deleted
```

A search that began before the merge still holds its snapshot, and with it the old segment. The file may be deleted meanwhile; on Linux and macOS its content stays readable until the last user lets go.

## A leaf

```mermaid
stateDiagram-v2
  [*] --> Opening
  Opening --> CatchingUp: files are good, or empty
  Opening --> CatchingUp: a checksum is wrong, files thrown away
  CatchingUp --> Ready: at most 1000 changes behind
  CatchingUp --> Ready: database away, but pages on disk
  Ready --> Ready: database away, keeps answering
  Ready --> [*]: stop, last commit
```

A leaf without any page and without the database stays "not ready": it would answer "nothing found", which is worse than no answer.

## A copy, seen from the root

```mermaid
stateDiagram-v2
  [*] --> Used
  Used --> Paused: 3 failures in a row
  Paused --> Trial: after 2 seconds, one call
  Trial --> Used: it answered
  Trial --> Paused: it failed
```

Slowness is not a state. It is a number, the average time multiplied by the open calls, and it fades within seconds, so a copy that has recovered is found again without anybody deciding it.
