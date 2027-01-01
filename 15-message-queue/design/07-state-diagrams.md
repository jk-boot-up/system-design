# 07 States

## A replica

```mermaid
stateDiagram-v2
  [*] --> Follower: the view names another leader
  [*] --> Leader: the view names this broker
  Follower --> Leader: elected, only from the in-sync set
  Leader --> Follower: a view with a higher epoch
  Follower --> Diverged: the leader does not know the last epoch or offset
  Diverged --> Follower: cut to the last common offset
  Follower --> Restarting: the leader has deleted what comes next
  Restarting --> Follower: empty log at the leader's first offset
  Leader --> Offline: no in-sync replica is alive
  Follower --> Offline: no in-sync replica is alive
  Offline --> Leader: an in-sync replica is back
```

Every arrow carries an epoch. A request with another epoch than the receiver's is refused, so a replica in an old state cannot take part in the new one by accident.

## The in-sync set as the leader sees it

```mermaid
stateDiagram-v2
  [*] --> Settled
  Settled --> Asked: a follower was behind for longer than the limit
  Settled --> Asked: a follower outside the set has caught up
  Asked --> Settled: the controller answered
  Asked --> Settled: a newer view arrived
  note right of Asked: the high watermark waits for both sets
```

## A partition inside a consumer group

```mermaid
stateDiagram-v2
  [*] --> Free
  Free --> Owned: granted to the member the target names
  Owned --> GivingBack: the target names somebody else
  GivingBack --> Free: a heartbeat no longer lists it
  GivingBack --> Free: the member was silent for a session
  Owned --> Free: the member left or was silent for a session
```

There is no state "owned by two" and no arrow that leads from one owner straight to another.

## A batch in the producer

```mermaid
stateDiagram-v2
  [*] --> Filling
  Filling --> Waiting: full, or its time is up
  Waiting --> Sent: the batch before it is finished
  Sent --> Confirmed: an answer with an offset
  Sent --> Sent: a retriable error or no answer, the same bytes again
  Sent --> Failed: refused for good, or too old
```

`Failed` after a timeout means "unknown", not "not stored". The producer starts a new sequence after it, so that the next batch does not look like a gap.
