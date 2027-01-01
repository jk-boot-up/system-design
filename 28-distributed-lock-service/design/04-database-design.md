# 04 Data design

There is no database under the lock service. It would have to be replicated and to fail over by itself, which is the very problem that is solved here. There are
three files per node, one table in memory, and one column in the store that is protected.

## Files on a node

All numbers are big-endian. Every record has a CRC-32C checksum.

**`vote`**, 16 bytes, replaced as a whole:

| Bytes | Content |
|---|---|
| 8 | term |
| 4 | node that got this node's vote in the term, or 0 |
| 4 | checksum |

**`log`**, only added to:

| Part | Bytes | Content |
|---|---|---|
| Header | 24 | magic number, index and term of the entry *before* the first one, checksum |
| Each record | 4 + 4 | length of the body, checksum of the body |
| | 8 + 8 | index and term |
| | n | the command; empty for the marker that starts a term |

An acquire takes about 24 + 1 + 38 + 12 + 8 + 20 + 1 = 104 bytes: record and entry header, kind, session id, client name, request number, a lock name of 18
characters, and the wish to wait.

When a follower has to replace entries, the new ones are written behind the old. Reading from the start then gives the right result, since an entry replaces
everything from its index on. The file is never changed in the middle, so a crash can only damage its end.

**`snapshot`**, replaced as a whole: index and term of the last entry in it, the table, a checksum. After 10,000 applied entries (5,000 in compose) the table
is written, and the log is rewritten without what the snapshot covers, except for the last tenth. That tail lets a follower that was away for a moment catch up from
the log.

## Order of writes

| Situation | Order | If the process dies in between |
|---|---|---|
| Take a snapshot | write snapshot, rename, sync directory; then rewrite the log | The log is longer than needed |
| Take over a snapshot from the leader | the same | The log ends before the snapshot; at the start it is recognised and emptied |
| Vote | write `vote`, sync, rename, sync directory; then answer | The candidate asks again and gets the same vote |
| Entries | write, sync; then answer | The leader never got an answer and sends them again |

## The table in memory

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/database-design--the-table-in-memory.dark.svg">
  <img alt="The table in memory diagram" src="diagrams/database-design--the-table-in-memory.light.svg">
</picture>

Next to these there are two counters: the last token and the number of the last event. **A lock exists only while somebody holds it.** That is the
reason for the shared counter: a counter per lock would have to stay for ever ([decision 0002](adr/0002-one-counter-for-all-tokens.md)).

Both maps are sorted by name. When a session with several locks ends, its locks are passed on in name order, so all five nodes give out the same tokens.

Not in the table, on purpose: the end of a lease. It would be a time on the clock of one machine, and the other four could not use it.

## The protected store

```sql
create table stock (
  item     text   primary key,
  quantity int    not null,
  fence    bigint not null default 0      -- the highest token this row has seen
);

-- read, and shut out everybody with an older token
update stock set fence = :token where item = :item and fence <= :token returning quantity;

-- write, if nobody newer has been here
update stock set quantity = :value, fence = :token where item = :item and fence <= :token;
```

No row changed means that the token is too old. The client must then forget what it computed, take the lock again and start with a fresh read. Any store that can
compare and change in one step can do this: most databases, object stores with conditional writes, a file server with a small program in front.

The fence belongs to the *data*, not to the lock. If one lock protects several rows, each row that is written carries the fence.
