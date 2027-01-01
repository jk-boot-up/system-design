# 05 Sequence diagrams

## A job fires on time

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--a-job-fires-on-time.dark.svg">
  <img alt="A job fires on time diagram" src="diagrams/sequence-diagrams--a-job-fires-on-time.light.svg">
</picture>

The waiting claim was there before the job fired. That is why a task starts soon after its time, although workers ask and are never told. If the notification were lost, the probe would wake the claim at most 200 ms later.

## A frozen worker comes back

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--a-frozen-worker-comes-back.dark.svg">
  <img alt="A frozen worker comes back diagram" src="diagrams/sequence-diagrams--a-frozen-worker-comes-back.light.svg">
</picture>

The heartbeats of worker A stop with it. If A only lost its connection, its own timer stops the task one second before the lease ends, and the target never sees the second write.

## A node takes over a shard while the old owner is firing

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--a-node-takes-over-a-shard-while-the-old-owner-is.dark.svg">
  <img alt="A node takes over a shard while the old owner is firing diagram" src="diagrams/sequence-diagrams--a-node-takes-over-a-shard-while-the-old-owner-is.light.svg">
</picture>

The takeover had to wait for the first transaction, because both need the same row. So the two owners never write side by side: everything the old one committed happened before the epoch changed, and everything after it is refused.
