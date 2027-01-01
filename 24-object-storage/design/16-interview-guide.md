# Interview guide

"Design an object store like S3." The question looks like a question about files. It is a question about **what happens when disks break**, and about **the order of two writes**: bytes and name.

## Questions to ask first

| Question | Why it changes the design | Assume, if nobody says |
|---|---|---|
| How large are the objects, and how many are small? | small ones cost metadata and requests, large ones cost disk and network | median 100 KB, a few up to 5 TB; most bytes in objects over 10 MB |
| How much data, how many requests? | number of disks, and whether one database is enough | 1 PB, 2,000 reads and 400 writes per second |
| How durable? | copies or erasure coding, and how fast to rebuild | eleven nines a year per object |
| Must a listing show a write at once? | decides the metadata store | yes |
| Can objects be changed in place? | if yes, this is another system | no, only replaced |
| One region or several? | latency of each write | one region with three zones |

Say what you leave out: billing, access lists, life-cycle rules.

## A plan for 45 minutes

| Minutes | What |
|---|---|
| 0–5 | Questions, and the interface: PUT, GET with range, DELETE, LIST, upload in parts |
| 5–10 | Estimate |
| 10–18 | The picture: gateway, metadata, storage nodes. A write and a read, step by step |
| 18–30 | The core: how the bytes survive. Copies or coding, placement, quorum, repair |
| 30–38 | One deep dive the interviewer chooses: small files, consistency, upload in parts, garbage |
| 38–43 | What breaks, and what you see on the dashboard |
| 43–45 | Growth to 100 times, and what you would do next |

## The estimate, aloud

- 1 PB of user data with 4+2 is 1.5 PB on disk. With 20% free space and disks of 16 TB: 1.5 PB / 0.8 / 16 TB = 118 disks. With three copies it would be 235. "That is why everybody codes."
- 2,000 reads per second of 500 KB on average: 1 GB per second, or 8 Gbit/s. Two or three gateways carry that; plan six.
- Stripes of 4 MiB: 1 PB / 4.2 MB = 240 million rows. At about 150 bytes: 36 GB. Fits one database with replicas.
- 118 disks at 2% failures per year: 2 to 3 disks die each year. With 118,000 disks it would be 6 or 7 each day. Repair is then not an exception but a steady load.
- Rebuilding 16 TB takes reading 64 TB. Over all other disks at 20 MB/s each: 64 TB / (117 × 20 MB/s) = 7.6 hours. **More nodes make repair faster**, because each stripe lies somewhere else.

## The core trade-off

Three copies: 3 bytes per byte, survive two losses, a read asks one disk, a repair reads what it writes. 4+2: 1.5 bytes, survive the same two losses, but a read asks four disks and a repair reads four times what it writes. So: **code what is large and cold,
copy what is small and hot.** Then name the sentence that shows depth: replication is the special case k = 1, so one code path does both.

Be honest about durability. "Eleven nines" comes from a model with independent failures. In real life software errors, operators and shared power are more likely. What helps against them: zones, versions, slow deletes, checksums.

## Deep dives

**Which comes first, the bytes or the name?** The bytes. A crash in between leaves garbage, which can be found. The other order leaves a name that points to nothing: data loss from the customer's view. And before the bytes, a note that an upload has begun,
so that the garbage is easy to find.

**How do you find a shard on a disk with a hundred million of them?** Not with a file each. Append them to large files, keep the offsets in memory, read with one access. Then talk about deletion: tombstones, compaction, and the trap that a tombstone thrown away
too early brings deleted data back.

**When is a write confirmed?** With k + 1 shards on disk. With k alone, a single failure loses confirmed data. With all, the slowest disk decides. The missing shard is a task in the same transaction.

**How do you read when a node is slow, not dead?** Ask for another shard after a short time and calculate. The code helps the tail latency, not only durability.

**How do you know that data is still good?** Checksum from the entrance to the disk, checked at each read; a scrub that reads everything in the background; an audit that compares names with bytes.

**How does listing with folders work?** There are no folders, only sorted keys. A delimiter groups them, and the scan jumps over each group. Without the jump, one folder with ten million objects makes the listing of its parent slow.

**What does complete do for an upload in parts?** It writes rows: part 1 starts at byte 0, part 2 at byte 100 million. No byte moves. It is idempotent, because the client may lose the answer after waiting an hour for the upload.

## More questions, with short answers

- *A node was down for ten minutes and comes back. What now?* Nothing. That is why we wait 15 minutes before rebuilding.
- *Twenty nodes vanish at once?* The network, not the disks. A brake stops the rebuild; otherwise the system finishes itself off with copy traffic.
- *Two clients write the same key?* The last commit wins. If they need more: `If-Match`, compared inside the transaction.
- *Someone reads while the object is deleted?* The bytes stay for some minutes after the name is gone.
- *What if the metadata grows out of one database?* Split by bucket and key range. A write touches one key, so no transaction crosses shards. A listing walks through neighbouring ranges.
- *One key is read 100,000 times per second?* A cache or a content delivery network in front; the version makes objects cachable for ever. Below that, more copies of hot objects.
- *Billions of objects of 1 KB?* Put them into the metadata row, or pack many into one stripe. The fixed cost per object, not the bytes, is the problem.
- *Could the same content be stored once?* By a hash as the name of the blob, with a reference count. It saves much for backups and little for photos, and it can tell an attacker whether a file exists. Not across customers.
- *Several regions?* Commit in one region, copy with the change feed, tell the customer the delay. Synchronous writes over regions cost a round trip of 80 ms or more each.
- *Encryption?* A key per object, wrapped by a master key in a key service. Deleting the key deletes the object everywhere, also in backups.

## Common mistakes

- Putting the bytes into the database, or the metadata onto the nodes without saying how listing works.
- Saying "three replicas" and stopping there: no word about repair, and none about the price.
- Naming erasure coding without knowing what a read with a missing shard costs.
- Forgetting garbage: failed uploads, replaced objects, parts that nobody completed.
- Treating durability and availability as one. An object that cannot be read for an hour is not lost.
- Rebuilding at once when a node is silent.
- Promising eleven nines with all shards in one rack.

## Try it here

`./run.sh demo` shows a flipped bit, two dead nodes and a rebuild in about two minutes. In the walkthrough, "Any four of six" calculates with real numbers from the code.
