# Flows

## How one stripe is read

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--how-one-stripe-is-read.dark.svg">
  <img alt="How one stripe is read diagram" src="diagrams/flow-diagrams--how-one-stripe-is-read.light.svg">
</picture>

A late node is not cancelled: if it answers before the others, its shard is used. The caller gets whichever four arrive first.

## How a repair decides

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--how-a-repair-decides.dark.svg">
  <img alt="How a repair decides diagram" src="diagrams/flow-diagrams--how-a-repair-decides.light.svg">
</picture>

The question in the second step saves most of the work after a short outage. A node that was away for 20 minutes returns with all its data, and the tasks that are still waiting vanish.

## How a node starts

It lists the volume files, deletes unfinished compactions, and reads all record headers in order. A shard record puts an entry into the index; a tombstone removes one. In the last file, a record whose data does not
fit its checksum is the torn end of the last write before the crash. It was never confirmed, so the file is cut there. If a header in the middle is damaged, the scan moves on by 8 bytes until it finds the next intact one.
