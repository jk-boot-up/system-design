# 10 Event catalogue

There is no message broker. The only events are rows of `projection_outbox`, written in the transaction of the change and read by the nodes themselves.

| Kind | Written when | Fields used | Effect on the shard | Safe to repeat | Safe out of order |
|---|---|---|---|---|---|
| `SCORE` | a score raised at least one best | player, score, achieved_at | `apply.lua` raises the player on the open boards of that moment | yes, a maximum | yes, a maximum |
| `BAN` | a moderator bans a player | player | `ban.lua` adds the name to the banned set and removes it from the open boards | yes | yes, the banned set refuses later scores |

Delivery is at least once. A row is deleted in the transaction that read it, after Redis has confirmed. Rows of a shard that cannot be reached are left alone and do not hold up the others.

## If other systems want to listen

A feed of scores for a reward system or an activity stream would come from `submission` through change data capture (reading the database's own log), or from the same outbox published to a broker. We do not do it, because nobody listens yet. When a consumer appears that does more than a maximum, such as "send a message when somebody passes you", it needs an order per player: partition by player id.
