# Capacity and performance

## The task in numbers

| Assumption | Value |
|---|---|
| People a day | 1,000,000 |
| Connected at the busiest moment | 5 %, which is 50,000 |
| Of these, typing right now | one in five, which is 10,000 |
| Keys a second while typing | 3 |
| Keys a day for each person | 2,000 |
| Other readers of the same text | 2 |

## From there to requests, bytes and machines

**Updates.** 10,000 × 3 = **30,000 a second**, nearly all with a single letter, because a receipt comes back before the next key.

**Messages out.** One receipt and two readers for each update: 90,000 a second. The 60,000 to readers have about 110 bytes each: 6.6 MB a second, or 53 Mbit/s for all servers together.

**Storage.** 1,000,000 × 2,000 = 2 billion updates a day, about 100 bytes each with the row around it: 200 GB a day. Nobody wants to keep that, so the log is cut. What stays for each document is two snapshots and at most about a thousand updates, which is 100 KB.

**Memory for connections.** A connection takes about 150 KB here, 117 of them in the heap. 50,000 × 150 KB = 7.5 GB, spread over all servers.

**Servers.** A pod with 768 MB takes 1,500 connections: 50,000 / 1,500 = **34 pods**. Each then stores 30,000 / 34 = 880 updates a second. In the test one server used 0.5 to 0.7 of a core for 500 a second, so plan one and a half cores for a pod, and a few pods more so that one may be missing.

**Database.** 30,000 small transactions a second. Here PostgreSQL used about one core for 1,000. So this is the part that must be divided: by document, over eight databases with about 3,800 transactions a second and four to six cores each. Nothing ever joins two documents, so the cut is clean.

## Measured here

Two servers of 384 MB, PostgreSQL and Redis share four processors with each other. Times in milliseconds from the key press. Commands, machine and further runs are in [results.md](../tests/performance/results.md).

| Load | Updates stored a second | Receipt p50 | p95 | p99 | At the other server p50 | p95 | p99 |
|---|---:|---:|---:|---:|---:|---:|---:|
| 40 texts with 5 writers, 2 keys a second each | 400 | 1.7 | 6.2 | 13.3 | 2.3 | 8.4 | 17.1 |
| the same, 4 keys a second | 799 | 2.1 | 25.8 | 148.0 | 2.8 | 34.8 | 190.8 |
| the same, 5 keys a second | 992 | 4.8 | 196.4 | 427.9 | 6.6 | 265.9 | 500.3 |
| one text with 50 writers, 5 keys a second | 250 | 2.9 | 12.3 | 23.7 | 3.8 | 14.0 | 24.9 |
| one text with 100 writers, 5 keys a second | 423 | 64.0 | 222.0 | 316.0 | 68.3 | 214.1 | 323.7 |
| 160 texts with 5 people, a key every 3 seconds | 237 | 1.9 | 7.6 | 17.5 | 2.5 | 10.3 | 23.3 |

The goals are 95 % of receipts within 100 ms and 95 % at the other readers within 200 ms.

- **Up to 800 updates a second both goals are met** with room to spare. Half of all receipts take 2 ms.
- **At 1,000 they are missed**: 196 and 266 ms. The typical edit still takes only 5 ms, but there are moments when everything waits.
- **Fifty writers in one text are no problem.** They store 250 updates a second, each told to 50 people.
- **A hundred writers in one text miss the receipt goal.** They wanted to type 500 letters a second and managed 423. Each letter goes to 100 people, so that is 42,000 messages a second. Part of the delay is the load generator itself, which stood still for up to 373 ms.
- In every run all writers and the database had the same text at the end.

## The bottleneck

For many texts it is the processor. At 1,000 updates a second PostgreSQL alone used a whole core, and the two servers, freshly started, one each. Together with everything else that is the whole Docker machine, and then transactions queue for a database connection. Twenty connections instead of ten did not help (p95 192 ms), because the connections were never what was scarce.

For one text it is the row lock. Commits come one after another, and what arrives meanwhile shares the next one. With 50 writers that hardly happens: 1.1 updates for each transaction. With 100 writers there are 3.2. **The system becomes more efficient when it is under pressure**, which is why the line bends and does not break.

## What the load test found

The first version passed all its tests, and both servers died in the first load test. Three causes, each worth knowing:

1. **Compression that could not be switched off.** The setting said "no", but Tomcat adds its own extensions to every list, and an empty list stays not empty. Each message of 100 bytes was compressed, for every reader. That was half of all garbage. Now the offer of the browser is removed before Tomcat sees it, and a test reads the real answer to the handshake.
2. **A buffer for the longest possible message in each connection.** 256 K characters, for messages of 50. The buffer is now 8 K, and the rare long message is put together from parts.
3. **No limit for connections.** With 1,200 on one server the heap was full and the server ended itself. Its people all went to the other one, which then died as well. Now a server takes 500 and answers 503 to the next. The client tries another address.

After the first two, half of all receipts at 1,000 updates a second took 30 ms instead of 206, both on servers that had just started. The third is the one that matters most: *a server that refuses a few is better than one that takes everybody down with it.*

## At 10 times the load

500,000 connections, 300,000 updates a second.

1. **Fewer transactions.** Wait 10 to 20 ms before a commit and put the updates of *several documents* into one. Nobody notices 20 ms, because typing never waits for the server.
2. **Less memory for silent connections.** Four out of five people only read. A server built on event loops holds such a connection in perhaps a tenth of the memory.
3. **More databases.** The document's id decides. Around 30 to 60 parts, with a table that says which part is where, so that a part can be moved.

## At 100 times the load

- **An owner for each document.** One server keeps the order in memory and writes the log in large blocks. The database is no longer asked who is next. The price is a new question: who owns a document when a server dies? That needs leases with growing tokens, so that an owner who was asleep cannot write over the work of the next.
- **Regions.** Each document lives where most of its people are. Typing stays immediate everywhere.
- **Readers apart from writers.** A text with a hundred thousand readers gets servers that only pass on, in two levels, and a message every 100 ms.

## Failure, in time

| Event | Until others see new edits again | Made of |
|---|---|---|
| Redis stops | up to 2 s, 1.9 s measured in the demo | the question to the database every two seconds |
| A server dies | a moment of waiting, a new connection, and what was missed from the log | its people spread over the others, if these have room |
| A server is full | one more attempt | 503 and the next address |
| The database stops | as long as it is gone | everybody goes on typing, nothing is stored, and it is sent again afterwards |
