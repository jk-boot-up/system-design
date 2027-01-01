# Data design

One PostgreSQL database, five tables. The schema is in `V1__documents.sql`.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/database-design--data-design.dark.svg">
  <img alt="Data design diagram" src="diagrams/database-design--data-design.light.svg">
</picture>

## How each question is answered

| Question | Access path |
|---|---|
| Append updates | Lock one row of `document`, insert into `document_update`, raise `head_seq` |
| What is new after 812? | Range on the primary key `(document_id, seq)` |
| Open a document | `document_snapshot`, newest first, then the range above |
| Which open documents have news? | `document` by a list of ids: one question for all documents of a server |
| My documents | Index on `document_member (user_id)` |

## Why the lock makes numbers trustworthy

A database sequence hands out 812 and 813 to two transactions, and 813 may commit first. A reader that sees 813 would wrongly believe it has everything before. Here a transaction takes its numbers from `head_seq` while it holds the row, and the lock is released by the commit. So whoever sees 813 can be sure that 812 is committed. The cost is that two transactions for the same document never overlap; different documents do not disturb each other.

## The form of an update

The body is a small binary form: numbers with seven bits to a byte, letters as numbers. One key press takes 13 bytes while counters are small and 17 on average in a long document, of which 4 are a checksum. `site`, `from_counter` and `next_counter` are repeated as columns for one reason: the unique constraint on `(document_id, site, from_counter)`. The service recognises repeated edits before that. The constraint is there for the day on which the service has a bug.

A snapshot holds, for every site, the next expected counter, and then the runs in document order: name of the first letter, parent, length, text or "deleted". It is not compressed by the service, because PostgreSQL compresses large values by itself.

## Growth and cutting

After every 500 updates the server that stored the last one writes a snapshot. The newest two are kept, and the log since the older of them. So the log of a document holds at least 500 and usually fewer than about 1,000 updates once it has been cut, whatever its age. The older snapshot is not waste. It is the way back when the newest cannot be read, and it lets clients that were away for a short time catch up with a few updates instead of the whole text.

Everything of a snapshot happens in one transaction: insert it, delete what it replaces. A crash leaves either the old state or the new one.

`document_site` grows by one small row for each time an editor is opened. It is needed as long as unsent text of that site may still arrive. A yearly job may delete rows of sites that never typed; none is included.

## Partitioning

All tables carry `document_id` first, and no transaction touches two documents. Splitting by a hash of the document over several databases needs no change in the design. Only "my documents" then needs an index of its own by user.
