# 02 Data flow

Which data moves where, and what form it has on each stretch. One fact shapes everything here: **a batch keeps its bytes from the producer's memory to the
consumer's memory**. The leader fills in two fields (offset and epoch) that lie outside the checksum, and nobody else writes to it.

## Messages

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--messages.dark.svg">
  <img alt="Messages diagram" src="diagrams/data-flow-diagrams--messages.light.svg">
</picture>

| Stretch | Form | Who checks it |
|---|---|---|
| Producer to leader | one batch in a frame | leader: size, checksum, sequence number, clock |
| Leader to file | the same bytes, plus offset and epoch | nobody needs to: it is the same buffer |
| Leader to follower | a region of the leader's file, many batches at once | follower: every checksum |
| Leader to consumer | a region of the leader's file | consumer: every checksum |

A fetch may end in the middle of a batch, because the leader cuts by bytes and does not look inside. The receiver drops the incomplete batch and asks for
it again. That costs a few repeated kilobytes and saves the leader from reading what it sends.

## Decisions

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--decisions.dark.svg">
  <img alt="Decisions diagram" src="diagrams/data-flow-diagrams--decisions.light.svg">
</picture>

Clients never talk to the controller. They ask any broker, and the answer may be a little old. That is harmless: the broker they then turn to refuses, and
they ask again.

## Positions of groups

A position is itself a message: key = group, topic and partition; value = offset. It goes into the internal topic `__offsets`, is replicated like any other
message, and is confirmed to the consumer only when it is committed. The topic is compacted, so it holds one message per group and partition, however long
the group has been running.
