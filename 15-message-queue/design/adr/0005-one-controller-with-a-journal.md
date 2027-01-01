# 0005 One controller with a journal

## Context

Somebody must decide which copy leads and who belongs to the in-sync set. Two different answers at the same time would destroy data. These decisions are rare: one per failure and partition, and a few when a broker returns.

## Options

| Option | What it gives | What it costs |
|---|---|---|
| Each partition votes for itself (Raft) | no central part at all | heartbeats and elections per partition; with three copies only one may fail |
| An external coordination service | proven, survives its own failures | another cluster to run, three more processes on a computer with 8 GB |
| Several controllers that agree by majority | survives the loss of one | a complete consensus protocol, as large as the rest of this system |
| **One controller, each decision forced to a journal first** | small enough to check completely; decisions are easy to follow | while it is down: no elections, no new topics, no change of in-sync sets |

## Decision

One controller. It is not in the path of messages, so it may be away for a while. `ClusterTest.aDeadControllerStopsNoMessageAndForgetsNothing` and the smoke test stop it and go on producing.

What is lost is only the overlap: a broker failing *while* the controller is away. If brokers fail 12 times a year and the controller is away for one minute, 12 times a year, the chance that a given broker failure falls into such a minute is 12 minutes ÷ 525,600
minutes, about 1 in 44,000.

The decisions themselves are in `ControllerState`, which knows neither disk nor network. 60 random histories of 300 steps each check its rules in well under a second.

## Consequences

- The controller's disk is precious, though small. Brokers refuse a view that is older than their own, so an empty controller cannot erase a cluster by accident. It must be restored from a snapshot.
- The heartbeat carries the news: the controller answers it as soon as something changes. A new leader is known everywhere after one round trip.
- Leader epochs make it harmless when a broker hears the news late.

## When to choose differently

In any installation where a person is not paid to restart it, replicate the controller: three or five processes that agree by majority on the same journal. `ControllerState` would stay as it is; the journal would be replaced by a replicated one. This is the first thing to change before real use.
