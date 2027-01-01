# Event catalogue

The system has no message broker with memory. Three kinds of news travel; each has its own way of surviving a loss.

| News | From, to | Carried by | Lost when | Repaired by |
|---|---|---|---|---|
| A place changed | Table to every places node | Rows with `changed_by_tx` between two horizons | Never: it is read, not sent | – |
| A friend moved | Node to nodes, channel `loc:<user>` | Redis pub/sub, at most once | A node is not connected at that moment | The next position; the reconciler within 15 s |
| A person changed friends or setting | Node to nodes, channel `friends-control` | Redis pub/sub, at most once | The same | The reconciler within 15 s; for the setting also the epoch, at once |

## `loc:<user>`

```json
{"user":"mara","lat":48.2128,"lng":11.6064,"at":1798761600000,"approximate":true}
{"user":"mara","lat":null,"lng":null,"at":1798761601000,"approximate":false}
```

- `at` is the clock of the node that took the position. Two nodes may differ by some milliseconds; a person sends once a second at most, so the order stays right.
- Without `lat` the person shares nothing any more. Receivers remove them whatever `at` says, because hiding must win.
- The position is already snapped when `approximate` is true. No receiver can find out more.
- Receivers ignore a position that is not newer than the one they have, so a repetition does no harm.

## `friends-control`

The body is a user id: "read the friends and the setting of this person again". It says *who* and not *what*, so a late or doubled message cannot bring back an old state; the database has the last word.

## Why no event for a place

A message "place 42 changed" would be a second truth beside the row, with its own ways to get lost or to come out of order. The table already has all that is needed, and one more reader costs one small
query twice a second. When other teams need the changes, decode the write-ahead log into a topic ([decision 0004](adr/0004-changes-by-transaction-horizon.md)).
