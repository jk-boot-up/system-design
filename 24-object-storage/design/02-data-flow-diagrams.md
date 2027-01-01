# Data flow

## From the client to the disks

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--from-the-client-to-the-disks.dark.svg">
  <img alt="From the client to the disks diagram" src="diagrams/data-flow-diagrams--from-the-client-to-the-disks.light.svg">
</picture>

An object of 10,000,000 bytes becomes three stripes: 4,194,304, 4,194,304 and 1,611,392 bytes. The shards of the last stripe have 402,848 bytes, a quarter of its data. On the disks the object takes
1.5 times its size, or 15,000,000 bytes, and 18 record headers of 48 bytes each.

What crosses each line: the client sends plain bytes once. The gateway sends 1.5 times as many to the nodes. PostgreSQL receives about 150 bytes per stripe and never sees the content. The
MD5 of the whole object becomes the ETag that S3 clients expect; it is not used for checking the disks, because it cannot be compared before the last byte.

## What moves in the background

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--what-moves-in-the-background.dark.svg">
  <img alt="What moves in the background diagram" src="diagrams/data-flow-diagrams--what-moves-in-the-background.light.svg">
</picture>

Two flows return the system to its rules after any crash. Missing data is found by comparing the stripes with the nodes, and garbage by comparing the nodes with the stripes. The fast ways (tasks written in the same transaction as the
change) handle nearly everything; the audit catches what fell between two steps.
