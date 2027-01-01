# 0004 An in-sync set instead of a majority

## Context

With `acks=all` the producer waits for other machines. For which ones? All, and one slow disk stops everybody. Some, and the next leader may be one that misses something.

## Options

With *n* copies:

| Option | Data survives the loss of | Waits for | Copies for two lost machines |
|---|---|---|---|
| All copies, always | n − 1 | the slowest, for ever | 3, but one dead machine stops writing |
| A majority (Raft, Paxos) | (n − 1) ÷ 2, rounded down | the fastest majority | 5 |
| **All that keep up; who does not is removed from the set** | as many as were in the set, minus one | the slowest that keeps up | 3 |

## Decision

An in-sync set with a minimum of two (`minInSync`). A follower that has not caught up for 2 seconds (10 in the cluster files) leaves the set; when it has caught up it returns. Below the minimum the partition refuses `acks=all`. Only members of the set may lead.

The disks decide this. The planned load keeps 50 TB with three copies. To survive two lost machines a majority needs five copies: 84 TB, two thirds more, and two more times each byte through the network.

## Consequences

- One slow follower can hold up producers for as long as the lag limit allows. A majority would not notice it. This is the price, and it shows in the 99th percentile.
- Somebody outside must keep the set and choose the leader: the [controller](0005-one-controller-with-a-journal.md).
- A change of the set is a small protocol of its own. While the leader does not know whether the controller has accepted the change, it waits for the members of both sets.
- If all members of the set die, the partition waits for one of *them*. When three brokers die in the same second, the controller removes them one after the other, and only the last one stays in the set, although the others have everything too. A newer
  refinement would remember those as well; this version does not.

## When to choose differently

For little data and high demands on delay, such as locks, configuration or the metadata of this very system, take a majority: one slow machine does not matter, and no outside judge is needed. There the fourth and fifth copy cost nothing.
