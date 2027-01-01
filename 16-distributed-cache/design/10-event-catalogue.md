# 10 Messages

There is no message broker. Three kinds of messages do the work of events, each with its own promise.

## Between nodes: copies
| Message | Sent when | Promise | If it is lost |
|---|---|---|---|
| `REPL SET key value ttl version` | After each set on the owner; in bulk after a change of the map | At most once, in any order | The copy is marked as behind and gets everything again within about a second |
| `REPL DEL key version` | After each delete, and the caller waits | Confirmed within 100 ms, or the caller is told | The caller repeats the delete |

The version makes both safe to repeat and to reorder. `ttl` is the remaining life in milliseconds, not a time of day, because the clocks of two nodes never agree.

## Between nodes: membership
| Message | How often | Content |
|---|---|---|
| `PING` → `PONG` | Four times per second between voters and everybody | Who I am, my incarnation, whether I am leaving, my map; the answer repeats the time at which the ping was sent |
| `PROPOSE` → `VOTE` | Only when somebody dies, joins or restarts | The next map and the epoch it starts from; yes or no |

## From the database to the cache: notes
| Row | Written | Promise |
|---|---|---|
| `cache_invalidations (cache_key, not_before)` | In the transaction of the change | At least once: the relay removes the row only after the cache confirmed |

A note that is handled twice deletes a key that is not there. The order of notes does not matter, because a delete carries no value.

## Log lines worth watching
`map-changed`, `rebalanced`, `forgetting-everything`, `left`, `task-failed`: one JSON object per line on standard output, with `node`, `epoch` and counts.
