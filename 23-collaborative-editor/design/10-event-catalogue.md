# Events

There is no event platform here. Two kinds of messages exist, and they differ in one thing: whether they may be lost.

## Kept: the log of a document

`document_update` is an ordered log of events, one for each update, and the only place from which the text can be rebuilt. Every reader (server or editor) remembers one number and asks for what follows. Repeating an event does no harm, because its counters show that it is known.

| Event | Fields | Read by |
|---|---|---|
| Update | number, site, first and next counter, edits | servers that have the document open; editors that come back |

## May be lost: the bus

Channel `editor:<document id>` in Redis, heard only by servers that have the document open.

| Message | Fields | If it is lost |
|---|---|---|
| Head | `node`, `head` | The regular look at the database finds the news within two seconds |
| Presence | `node`, `changed`, `gone` | The next movement or the renewal every ten seconds repairs it; entries of a dead server end after 30 seconds |

The bus carries the number of the new head and not the update itself. A server that hears "813" and has 811 must read 812 anyway, so one way of getting updates is enough, and it is the one that cannot have gaps.

## If others need to know

A search index or a notification service would read the same log by number. For many of them, the log would be copied to Kafka with the document as the key, so that the order within a document stays. Nothing in this system needs that.
