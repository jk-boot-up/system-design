# Specification

## Purpose

A service that publishes programming problems, accepts programs from strangers, runs them safely, and answers with a verdict. Contests add a board. This document says **what** must hold; the other documents say how.

## Words

| Word | Meaning |
|---|---|
| Submission | One program for one problem, sent by one person |
| Verdict | The answer to a submission, one of eight |
| Test | An input with its expected answer. Samples are visible, the others are hidden |
| Task | Work for one runner: compile a submission, or run up to five of its tests |
| Runner | An agent and a sandbox |
| Lease | The time for which a task belongs to a runner that gives no sign of life |
| Attempt | How often a task has been handed out; the number fences off late results |
| Generation | How often a submission has been judged from the start |
| Flow | All the work of one person in the fair queue |
| Wall | One measure that holds a hostile program |

## Verdicts

| Verdict | Given when | Costs a penalty in a contest |
|---|---|---|
| `ACCEPTED` | Every test passed | |
| `WRONG_ANSWER` | The program ended well, and the checker refused its output | yes |
| `TIME_LIMIT` | More processor time than allowed, or stopped by the clock | yes |
| `MEMORY_LIMIT` | More memory than allowed | yes |
| `OUTPUT_LIMIT` | More than one megabyte of output | yes |
| `RUNTIME_ERROR` | An exit code other than 0, or a signal | yes |
| `COMPILE_ERROR` | The compiler refused it, or reached its own limit | no |
| `INTERNAL_ERROR` | The judge failed three times | no |

## Limits

| Limit | Value | Reason |
|---|---|---|
| Source | 65 536 bytes | More is data hidden in a program |
| Processor time in Java | 2 × the problem's limit + 500 ms | The virtual machine starts slowly and then runs fast |
| Processor time in Python | 4 × the problem's limit + 100 ms | Interpreted |
| Wall time | 3 × processor time + 2 s | Only there to stop programs that wait |
| Memory | The problem's limit, and 96 MB more for the Java virtual machine | The virtual machine is not the contestant's choice |
| Output | 1 000 000 bytes | |
| Processes and threads | 64 | A Java program needs about twenty for itself |
| Compiling | 8 s of processor time, 20 s of wall time, 260 MB | A compiler can be attacked |
| Waiting submissions for each person | 20 (60 in the local stack) | Protects the store; the order is fair without it |
| Tests in one task | 5 | See [decision record 0006](adr/0006-fan-out-tests.md) |
| Lease, heartbeat, attempts | 15 s, 4 s, 3 | Three missed heartbeats are a dead runner |

## What must always hold

1. **Containment.** A submission cannot reach the network, read a file that is not its own, write any file, signal a foreign process, gain a right, or exceed a limit without being stopped.
2. **No trace.** After a submission ends, no process and no file of it is left in the sandbox.
3. **No answers inside.** Expected answers never enter a sandbox.
4. **One verdict.** A generation of a submission gets exactly one verdict: that of its lowest failing test, in whatever order runners answer.
5. **Nothing lost.** Every accepted submission gets a verdict, also if runners or judge-service stop at any point.
6. **Late is void.** A result with an old attempt or generation changes nothing.
7. **One key, one submission.** The same idempotency key never makes two.
8. **Fair.** Among people with waiting work, service is shared by weight. Every waiting task is run at some time.
9. **The board is a function of the submissions.** Judging again, repeating and reordering lead to the same board.
10. **The judge's fault is free.** An internal error never costs a penalty.

Each of these has at least one test. Numbers 1 to 3 are checked in `ContainmentIT` and `TaskRunnerTest`, 4 to 9 in `CoreTest` and `JudgeIT`.

## The problems

Invented for this judge. Their inputs come from fixed seeds and their expected answers from model solutions, which are compared with slow and obvious solutions in `ProblemSeederTest`.

| Problem | Asks for | Teaches the judge |
|---|---|---|
| Tide marks | How often a level is higher than all before | The simple path, a strict comparison as a trap |
| Calm voyage | Longest run of days in which the wind differs by at most k | Telling a linear from a quadratic solution |
| Seed mixture | Best share in k neighbouring bags | Comparing numbers with a tolerance |
| Lantern street | Cheapest set of lanterns that lights every house | An answer that is a word instead of a number |

## Boards

More solved problems win, then less penalty. The penalty of a solved problem is the minute of its accepted submission, counted from the start, plus 20 for each wrong one that was sent before it. The time of sending counts, never the time of the verdict. Equal results share a rank. From the freeze on, the public sees new
submissions as pending; contestants see their own verdicts. After the end an administrator reveals the result.

## Outside

Interactive problems, checkers written by authors, teams, editing problems in a browser, payment, and a login service.
