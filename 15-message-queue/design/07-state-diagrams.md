# 07 States

## A replica

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--a-replica.dark.svg">
  <img alt="A replica diagram" src="diagrams/state-diagrams--a-replica.light.svg">
</picture>

Every arrow carries an epoch. A request with another epoch than the receiver's is refused, so a replica in an old state cannot take part in the new one by accident.

## The in-sync set as the leader sees it

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--the-in-sync-set-as-the-leader-sees-it.dark.svg">
  <img alt="The in-sync set as the leader sees it diagram" src="diagrams/state-diagrams--the-in-sync-set-as-the-leader-sees-it.light.svg">
</picture>

## A partition inside a consumer group

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--a-partition-inside-a-consumer-group.dark.svg">
  <img alt="A partition inside a consumer group diagram" src="diagrams/state-diagrams--a-partition-inside-a-consumer-group.light.svg">
</picture>

There is no state "owned by two" and no arrow that leads from one owner straight to another.

## A batch in the producer

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--a-batch-in-the-producer.dark.svg">
  <img alt="A batch in the producer diagram" src="diagrams/state-diagrams--a-batch-in-the-producer.light.svg">
</picture>

`Failed` after a timeout means "unknown", not "not stored". The producer starts a new sequence after it, so that the next batch does not look like a gap.
