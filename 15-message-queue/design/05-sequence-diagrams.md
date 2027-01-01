# 05 Sequences

## A message is produced with `acks=all`

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--a-message-is-produced-with-acks-all.dark.svg">
  <img alt="A message is produced with `acks=all` diagram" src="diagrams/sequence-diagrams--a-message-is-produced-with-acks-all.light.svg">
</picture>

Nobody sends a confirmation. The next request of a follower *is* the confirmation, because it names the offset it needs next. The producer therefore waits for one round trip between brokers on top of its own.

## The answer is lost and the leader dies

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--the-answer-is-lost-and-the-leader-dies.dark.svg">
  <img alt="The answer is lost and the leader dies diagram" src="diagrams/sequence-diagrams--the-answer-is-lost-and-the-leader-dies.light.svg">
</picture>

Broker 2 never spoke to this producer. It knows the sequence numbers because they are in the batches it copied.

## An old leader wakes up

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--an-old-leader-wakes-up.dark.svg">
  <img alt="An old leader wakes up diagram" src="diagrams/sequence-diagrams--an-old-leader-wakes-up.light.svg">
</picture>

Messages 60 to 62 disappear from broker 1. No producer with `acks=all` had been told that they are safe. A producer with `acks=1` had been: this is exactly the moment in which it loses messages.

## A member joins a group

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--a-member-joins-a-group.dark.svg">
  <img alt="A member joins a group diagram" src="diagrams/sequence-diagrams--a-member-joins-a-group.light.svg">
</picture>

Partitions 0 and 1 are read without a pause. Partitions 2 and 3 rest for about two heartbeats.
