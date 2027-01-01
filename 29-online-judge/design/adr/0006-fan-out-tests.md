# 0006 Tests are shared out in tasks of five

## Context

A problem has eight to ten tests here and often fifty to a hundred elsewhere. Each test starts a new process. People wait for the verdict of all of them, and a program that fails early should not use up machines.

## Options

| Option | For | Against |
|---|---|---|
| All tests in one task | One claim, one report; stops at the earliest failure | A long problem takes as long as the sum of its tests |
| One task for each test | Shortest wait if many runners are free | A claim, a report and a load of the program for each test; many tests run for nothing after a failure |
| **Tasks of five** | Nearly the speed of the split with a fifth of the messages | A rule is needed to bring the parts together |

## Decision

Tasks of five. The verdict is that of the lowest failing test. A failure in test 7 is not final while a task with lower tests is open, and it cancels every task above it at once. `TestPlan` holds this rule, and a test compares it with a single runner over three thousand random orders.

The compiled program is stored in PostgreSQL until the verdict, so each runner can load it without compiling again. Compiling a small Java program took 635 ms of processor time in the containment tests, more than most of its tests need.

## Consequences

- With two runners, ten tests take about half the time; with a full queue nothing is gained, because every runner is busy anyway.
- A wrong program can cost some tests more than with one runner. At most the tests that were running at the moment of the failure, and those before the next heartbeat, are wasted.
- Verdicts do not depend on which machine was fast.

## When to choose differently

If tests are very long, for example a minute each, give each its own task. If a contest counts partial points, there is no early end: run everything and add up. If tests take a few milliseconds, one task is enough.
