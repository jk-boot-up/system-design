# 0008 Test the protocol in a simulator that can replay every accident

## Context

Mistakes in a consensus protocol show up when three rare things happen in one order: a crash between two writes, an old message, an election. On real
machines such a history appears once a month and never again when somebody looks.

## Options

| Option | Good | Cost |
|---|---|---|
| Unit tests per message | Quick, exact | Cover only the orders somebody thought of |
| Real containers that are killed and frozen | Real disks and sockets | Minutes per test, and a failure cannot be repeated |
| A formal model | Covers all orders within small bounds | Checks the model, not this code |
| **The real code in a simulated world** | A minute of cluster life takes a fraction of a second; one number replays it exactly | The code must keep away from clocks, threads and random numbers |

## Decision

`SimCluster` runs five `LockServer`s and six clients in one thread. One seed decides the delays, losses, repetitions, cuts, crashes, power failures and
frozen clients. After every single event it checks: one leader per term; no entry committed twice with different content; equal tables at equal positions; events
without gaps. And for the clients: no two believe at the same time that they hold the same lock, and tokens only grow.

## Consequences

- One run of 150 seeds: 1,600,173 messages, 79,635 entries committed, 23,940 locks granted, 3,081 crashes, 1,447 terms. No rule was broken.
- The checks are themselves tested. With disks that report a write before it happened, 37 of 40 histories break a rule.
- A few container tests remain, for what a simulator cannot show: real `SIGKILL`, real freezes, real files.

## When to choose differently

Code that mostly calls other systems gains little from this; there the containers are the better test.
