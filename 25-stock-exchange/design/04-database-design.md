# Data on disk and in tables

There are two kinds of storage. The engine owns files and trusts only them. PostgreSQL holds what can be computed again, and the witness row.

## 1. Files of an engine

```
/data/member                                   "this disk took part before"
/data/journal/journal-0000000000000001.log     commands, 64 bytes each, 1,048,576 in a segment (64 MB)
/data/events/events-0000000000000001.log       events, 80 bytes each, 1,048,576 in a segment (80 MB)
/data/snapshots/snapshot-0000000000250112.bin  the whole state at one command; the newest two are kept
```

Record *n* is in segment ⌊(*n* − 1) / 1,048,576⌋, at byte ((*n* − 1) mod 1,048,576) × size. All numbers are little-endian.

### Command, 64 bytes

| Byte | Field | |
|---|---|---|
| 0 | sequence number | 8 bytes; the order id of a new order |
| 8 | time | nanoseconds since 1970, given by the sequencer |
| 16 | order id | for cancel and replace |
| 24 | amount | for deposits |
| 32 | account | |
| 36 | client order id | |
| 40 | price | cents |
| 44 | quantity | |
| 48 | epoch | which leadership wrote it |
| 52 | symbol | 2 bytes; −1 is money |
| 54 | type | 1 new, 2 cancel, 3 replace, 4 deposit, 5 halt, 6 resume |
| 55 | side | 1 buy, 2 sell |
| 56 | kind | 1 limit, 2 post-only, 3 IOC, 4 FOK, 5 market |
| 57 | empty | 3 bytes |
| 60 | checksum | CRC-32C of bytes 0 to 59 |

The event record is in the [event catalogue](10-event-catalogue.md).

### What a broken file means

| Found at the start | Meaning | Action |
|---|---|---|
| The last records are broken, nothing good after them | The process died while it wrote | Cut them off. Nobody was told about them |
| A broken record with good ones after it | The disk is damaged | Stop. Somebody must restore the file from the other node |
| A segment is missing | A mistake by a person or a script | Stop |
| A snapshot with a wrong checksum | Damaged, or from a broken write | Use the one before, and replay more |

### Who makes snapshots

The standby makes one at every 250,000th command, because making one means standing still. The leader makes none by itself. So a leader that led for long and then dies has only old
snapshots on its own disk, and replays everything after them when it returns: after 100 million commands that takes minutes (the measured speed is in the
[capacity document](14-capacity-and-performance.md)). Trading does not wait for it, because the other node leads; only the safety net is missing for that time. `POST /snapshot` on the
leader after the close avoids it. Fetching a snapshot from the other node would be the next improvement.

## 2. Tables

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/database-design--tables.dark.svg">
  <img alt="Tables diagram" src="diagrams/database-design--tables.light.svg">
</picture>

| Table | Written by | Notes |
|---|---|---|
| `feed_position` | projector | One row. It is locked first in every batch, so several gateways take turns |
| `orders` | projector | `filled_value / filled` is the average price, without rounding in the table. Space is left on each page (`fillfactor = 80`), so that a fill changes the row in place |
| `trades` | projector | The key is the event number. A second insert of the same event would fail loudly |
| `candles` | projector | One minute each. Five minutes and hours are computed when asked |
| `book_levels` | projector | The public book at `feed_position`, so a gateway starts without reading the whole history |
| `balances` | projector | Symbol −1 is money in cents |
| `market_state` | projector | Last price and halt |
| `leadership` | engines | The witness row. It is created by the engines and not touched by the gateway |

### Indexes and the questions they answer

- `orders (account, id DESC)`: "my last orders", page by page, without an offset.
- `orders (account) WHERE status = 'OPEN'`: "my open orders" and the reserved money. It stays small, because most orders are closed.
- `trades (symbol, event_seq DESC)`: the last trades of an instrument.

### Writing quickly

The projector reads up to 5,000 events and folds them: ten changes of one order become one row. Rows travel in statements with many values. Its transaction does not wait for the disk
(`synchronous_commit = off`, for this transaction only). If the database loses its last moment, the rows and the position are lost *together*, and the projector reads the same events
again. The witness row is the opposite: its change must be on the disk before a node may lead, so the engines keep the normal setting.

### Why the tables can be thrown away

Set `next_event` to 1, empty the tables, start a gateway: it reads the event file from the beginning and builds them again. This is also the way to change the structure of a
table without a careful migration of old rows. What is *not* there: refused orders. They are in the journal and in the event file.

## 3. Sizes

| Data | For each | 100 million commands a day |
|---|---|---|
| Journal | 64 bytes a command | 6.4 GB |
| Events | 80 bytes, about 3 events a command | 24 GB |
| `orders` row with its indexes | about 200 bytes, half of the commands are new orders | 10 GB |
| `trades` row with its indexes | about 150 bytes, one trade for ten commands | 1.5 GB |
| Snapshot | 24 bytes an open order, 16 a remembered id, 44 an account | 17 MB with 500,000 open orders |

Old months of `orders` and `trades` would be partitions by month, which can be detached and archived as a whole.
