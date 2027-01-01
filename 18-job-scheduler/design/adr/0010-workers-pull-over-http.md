# 0010 Workers ask for work, over plain HTTP

## Context

Tasks are run by code that belongs to other teams, in other languages, on machines the scheduler does not know.

## Options

| Option | Good | Cost |
|---|---|---|
| The scheduler calls a web address per task | no worker to run | the scheduler must know every address, hold connections for long tasks, and guess how much each target can take |
| The scheduler starts a container per task | strong isolation | seconds of start-up per task, and a cluster to manage |
| Workers read the database themselves | one hop less | every worker has the database password and depends on the table layout |
| **Workers ask the scheduler: claim, heartbeat, end** | **three calls, any language; a worker takes only what it has room for** | an idle worker holds one open request |

## Decision

A worker asks for as many tasks as it has free slots and waits up to 15 seconds for an answer. The request waits on a virtual thread in the scheduler, so a thousand waiting workers are a thousand small objects. The worker in this repository uses the JDK alone, without a framework, to
show how little is needed. It knows several scheduler addresses and moves on when one does not answer.

On a planned stop the worker takes no new tasks, lets the running ones finish, and hands the rest back as `RELEASED`. They start elsewhere at once and lose no attempt.

## Consequences

- Load control is free: a slow worker asks less often. Nothing has to be configured on the server.
- Workers may sit behind a firewall that allows only outgoing connections.
- The scheduler's API is part of every task's path. That costs one round trip per claim, spread over a batch, and one per end.
- A worker names the handlers it has. Tasks for a handler that no worker has will wait; the metric for the age of the queue shows that.

## When to choose differently

For very many short calls to services that already exist, pushing over HTTP avoids running workers. For untrusted code, start a container or a small virtual machine per task.
