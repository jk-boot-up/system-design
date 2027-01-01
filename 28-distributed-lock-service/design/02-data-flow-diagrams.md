# 02 Data flow

## A change

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--a-change.dark.svg">
  <img alt="A change diagram" src="diagrams/data-flow-diagrams--a-change.light.svg">
</picture>

Input is checked at the edge: length and form of names, limits, rights. What reaches the log is known to be well formed, because a command that one
node could not read would stop all five.

## A confirmed read or a renewal

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--a-confirmed-read-or-a-renewal.dark.svg">
  <img alt="A confirmed read or a renewal diagram" src="diagrams/data-flow-diagrams--a-confirmed-read-or-a-renewal.light.svg">
</picture>

There is no disk in this picture. One round is on its way at a time; all reads and renewals that arrive meanwhile wait for it and share the next one.

## A watch

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--a-watch.dark.svg">
  <img alt="A watch diagram" src="diagrams/data-flow-diagrams--a-watch.light.svg">
</picture>

A follower learns that an entry is committed with the next message from the leader, at the latest with the next heartbeat after 150 ms. So watchers are
a moment behind the leader, but never see events in a different order.

## Which data goes where

| Data | Leader memory | Follower memory | Disk | Leaves the cluster |
|---|---|---|---|---|
| Locks, queues, sessions, last token | yes | yes | log and snapshot | without session ids |
| Ends of leases | yes | no | no | no |
| Vote and term | yes | yes | `vote` file | in `/v1/status` |
| Waiting HTTP requests | yes | no | no | no |
| Client tokens | only their hashes | only their hashes | no | no |
