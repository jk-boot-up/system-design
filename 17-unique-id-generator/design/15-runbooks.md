# Runbooks

## A node or all nodes answer `window-ended`
1. `GET /v1/node` on the node. Is `reservedUntil` in the past, or is `clockOffsetMs` large?
2. **All nodes, in the past:** the database is away or does not accept writes. Repair it. The nodes recover at their next renewal, within ten seconds; do not restart them: a new
   process cannot start without the database, while an old one still gives out UUIDs and numbers from its ranges.
3. **One node, large positive offset:** its clock is ahead. Take the machine out, repair its time service, then put it back.
4. **One node, no offset, others are well:** it cannot reach the database. Look at the network policy and at the connection pool.

## A node answers `clock-behind`
The clock went back by more than 50 ms. The answer contains the time to wait. If it is a few seconds, wait. If it is hours, the clock was far *ahead* before: identifiers from that time are
valid and unique, but carry a time that is too late. Do not try to repair them. Repair the time service. A restart does not help and is not meant to: the new process may not start
before the end of the old identifiers either, unless it gets another worker number with an older end, and then it goes on with the wrong clock.

## `none_free`: no worker number
1. `SELECT count(*) FROM worker_lease WHERE reserved_until > extract(epoch FROM now()) * 1000;`
2. Near 1024? Then processes start and die without end. Find the one that crashes; numbers become free after 60 seconds.
3. `SELECT worker_id, owner, to_timestamp(reserved_until / 1000.0) FROM worker_lease ORDER BY reserved_until DESC LIMIT 5;` An end that lies *years* ahead was written with a wrong database
   clock. **Do not lower it** unless you are sure that no identifier with a later time exists: search the largest identifier in the callers' tables first.

## The database was restored from a backup
The rows are now older than reality. Before any node starts:

```
-- every window ends one hour after the restore, so nothing old can be repeated
UPDATE worker_lease SET reserved_until = (extract(epoch FROM now()) * 1000)::bigint + 3600000, epoch = epoch + 1;
```

One hour without Snowflake identifiers is too long? The safe value is only: later than every identifier given out so far. If all old nodes are stopped and their clocks were right, that is
*now*: set `reserved_until` to now and start.

For each series, find the largest number in the table of its owner, add two of the largest ranges, and set `next_value` to that:

```
UPDATE number_series SET next_value = greatest(next_value, 1000000 + 2 * 1000000) WHERE tag = 'orders';
```

## A caller reports a duplicate
1. Is it a repeated write of the same row? Then all is well: the primary key did its work.
2. `GET /v1/ids/{id}` for the time and the worker number.
3. Find the owners of that number around that time in the logs. Two owners with overlapping windows mean that the database forgot a write: look for a failover or a restore.
4. Was the identifier made by another tool with the same layout? Then two systems share one number space. Give each its own range of worker numbers.

## Bringing in a new code key
1. Make 32 random bytes or more: `openssl rand -base64 48`.
2. Add it as the next letter **everywhere** codes are read: `A=old,B=new`. New codes begin with B as soon as a node has it, so roll out to the readers first.
3. Never remove an old letter while old links exist.

## Stopping everything cleanly
Stop the callers, then the nodes with SIGTERM. Each gives its number back; `owner` is empty in every row afterwards. Then the database.
