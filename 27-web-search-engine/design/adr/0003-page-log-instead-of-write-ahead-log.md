# 0003 Copies read a compacted log of pages

## Context
Each shard has two copies. Both must receive every change, in the same order, also after one of them was away for an hour. And a leaf that crashes must not lose changes it has accepted.

## Options
| Option | Gives | Costs |
|---|---|---|
| The root writes to both copies | simple picture | one call fails and the copies differ; who repairs it? |
| One copy is the leader and passes on | the order is clear | choosing a leader, a write-ahead log on each leaf, catching up, all written by us |
| Kafka, one partition for each shard | a proven log | about 500 MB more memory here, a second system beside the database |
| One table whose rows carry change numbers | log, page store and repair in one; 160 MB | the database limits the rate of writing |

## Decision
The table `page` is the log. A change overwrites the row of its page and gets the next number of the shard. Leaves ask for what is newer than their position. They have no write-ahead log: a commit stores the position together with the index, and after a crash they ask again from there.

## Consequences
- A copy that is new, old or damaged heals with the same few lines: read from your position.
- The table never holds more rows than there are pages.
- The number is taken under a row lock that lasts until the commit. Without it a reader could step over a change that committed late; the container test with six writers checks this.
- Changes of one shard queue up behind each other. At 23 changes a second for each shard, the design target, this is far from a limit.
- Without the database nothing new can be written. Searching goes on.

## When to choose differently
When several other systems need the stream of pages, or when a shard gets thousands of changes a second: use a compacted Kafka topic. Only `PageLog.after` would change.
