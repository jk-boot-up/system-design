# 0007 Two servers that share nothing, and a log that is forced once a second

## Context

The monitoring must work when other things do not. How safe must a sample be, and what may the monitoring itself depend on?

## Options

| Option | What is lost | What it costs |
|---|---|---|
| Memory only | up to three hours when a process ends | nothing |
| Log, handed to the operating system, forced every second | process killed: nothing; power cut: one second | one write call a scrape |
| Log, forced at every scrape | nothing | 133 forced writes a second to protect single dots |
| Replication through consensus | nothing, even with a broken disk | three nodes that must reach each other: the monitoring fails with the network it should watch |
| Two servers, each scrapes everything | a gap in one, not in the other | everything twice: CPU, disk, scrapes |

## Decision

Two independent servers, each with its own log that is forced once a second (`Wal.append` hands over, `Wal.sync` forces).

They do not talk to each other about data. Each scrapes the other as a target, so a missing twin is an ordinary `up == 0`.

## Consequences

- The two servers scrape at the same planned times but not at the same instant, and their numbers differ slightly. A viewer should stay on one of them; the Kubernetes service has session affinity for this reason.
- A gap after an outage stays. Copying from the twin is possible (its blocks are plain files) but is not automated.
- Every alert is reported twice. The router handles that (decision 0006).
- A wrong configuration hits both. That is why the StatefulSet updates one copy after the other.

## When to choose differently

Replicated storage behind the servers when metrics become a product that customers pay for, or when history over years has to be complete. Then this pair stays in front for alerts, because alerts must not depend on the big system.
