# 0006 Five nodes, an odd number, fixed

## Context

Raft works while a majority is up. Which size is worth its machines?

## Options

With a chance of 1 % that a given node is down, independently of the others:

| Nodes | Majority | May fail | Chance that the service stops | Copies per change |
|---|---|---|---|---|
| 1 | 1 | 0 | 1 % | 0 |
| 3 | 2 | 1 | 3 × 0.01² × 0.99 + 0.01³ = 0.030 % | 2 |
| 4 | 3 | 1 | 6 × 0.01² × 0.99² + … = 0.059 % | 3 |
| **5** | 3 | 2 | 10 × 0.01³ × 0.99² + … = 0.0010 % | 4 |
| 7 | 4 | 3 | 35 × 0.01⁴ × 0.99³ + … = 0.00003 % | 6 |

Four nodes are *worse* than three: they also stop at the second failure, and there is one more node that can fail.

## Decision

Five nodes over three zones, as 2 + 2 + 1. One can be taken down for maintenance and another may still fail. The list of members is part of the
configuration and does not change at run time.

## Consequences

- A change waits for the second-fastest of four followers, so one slow node does no harm.
- More nodes would not make it faster. All changes pass through one leader. More throughput needs several independent groups, each with its own part of
  the names.
- A node with an empty disk must not simply join: it may have voted or confirmed entries before and would forget both. The
  [runbook](../15-runbooks.md) shows the safe way, with a short stop of the cluster. Changing members while running is the largest thing left out here.

## When to choose differently

Three nodes are right for development and for a service whose short outage is harmless. Seven are worth it only where two failures at once are really
expected, for example over five zones.
