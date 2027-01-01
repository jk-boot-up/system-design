# 10 Events

Two kinds of messages exist: events for watchers, and the messages between nodes. There is no message broker.

## For watchers

```
id: 124
data: {"type":"granted","lock":"stock/lamp","owner":"quick","token":8}
```

| Type | When | Token |
|---|---|---|
| `granted` | A client gets the lock, at once or from the queue | its new token |
| `queued` | A client starts to wait | 0 |
| `released` | The holder gave it back or closed its session | the token that ended |
| `lease_expired` | The holder's lease was over | the token that ended |
| `wait_ended` | A client stopped waiting or its session ended | 0 |

- **Numbers** have no gaps and are the same on every node, because the table itself counts them. A watcher that loses its connection continues at another node
  with `Last-Event-ID` or `?after=`.
- **Every node remembers 4,096 events.** Who asks for older ones, or watches a node that took over a snapshot, first gets `event: gap`. It must then
  read the locks again, since something was missed.
- An event is news, not a permission. When a watcher sees `released`, somebody else may already hold the lock. Whoever wants it must ask for it.

## Between nodes

| Message | From, to | Content |
|---|---|---|
| `VoteRequest`, `VoteResponse` | candidate, all | term, position of the last entry; `probe` for a mere question |
| `AppendRequest` | leader, follower | entries after a position, how far is committed, number of the round. Without entries: a heartbeat |
| `AppendResponse` | follower, leader | how far the logs agree, or where to try next; number of the round |
| `SnapshotRequest` | leader, follower | the whole table, when the log does not reach back far enough |
| `TakeOver` | leader, follower | "start an election now", before a planned stop |

They may be lost, repeated or overtaken. The simulator does all three.
