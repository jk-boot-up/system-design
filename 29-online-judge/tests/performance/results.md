# Measured results

Apple M2, 8 cores, 8 GB, macOS; Docker with 4 processors and 4 GB; Java 25, Python 3, PostgreSQL 18.7; 2 January 2027. The Mac was in low power mode and short of memory, so a quiet computer will be faster, above all at the slow end. The load program runs in Docker beside the system and takes processor time from it.

What these numbers mean is in [document 14](../../design/14-capacity-and-performance.md). All of it: `./run.sh up`, then `./run.sh load`.

## The judge-service and PostgreSQL alone

The real runners are stopped. 16 pretended ones claim tasks and answer at once. 40 people send the same small program without a pause for 20 seconds. This shows how many runners the service could feed.

| | Number | A second | p50 | p95 | p99 | Longest |
|---|---:|---:|---:|---:|---:|---:|
| Submissions accepted | 4,000 | 200.0 in 20 s | 43.4 ms | 181.2 ms | 301.6 ms | 595.8 ms |
| Tasks claimed, with waiting | 12,000 | 351.0 | 13.7 ms | 51.9 ms | 116.3 ms | 374.4 ms |
| Results taken | 12,000 | 351.0 | 17.4 ms | 56.4 ms | 122.2 ms | 413.6 ms |

Three tasks make a submission, so 117 submissions a second were finished. 7,429 requests were refused with 429, because a person may have 60 programs waiting. No errors. The queue was empty 34.2 seconds after the start.

## The whole system with two real runners

6 people send real programs for 60 seconds, and each waits for the verdict before sending the next.

| Program | Verdicts | p50 | p95 | p99 | Longest |
|---|---:|---:|---:|---:|---:|
| All | 229, 3.7 a second | 1,546 ms | 2,539 ms | 2,986 ms | 3,313 ms |
| Tide marks in Java | 47 | 2,353 ms | 2,986 ms | 3,313 ms | 3,313 ms |
| Tide marks in Python | 46 | 1,231 ms | 2,031 ms | 2,526 ms | 2,526 ms |
| Calm voyage in Python | 46 | 1,753 ms | 2,065 ms | 2,785 ms | 2,785 ms |
| Seed mixture in Python | 45 | 1,387 ms | 2,126 ms | 2,586 ms | 2,586 ms |
| Tide marks in Python, with a mistake | 45 | 1,029 ms | 1,908 ms | 2,225 ms | 2,225 ms |

1,840 tests were run, 29.9 a second. Every verdict was the expected one. Accepting a submission took 7.0 ms (p50) and 35.2 ms (p99).

| Container, in the middle of the run | Processor | Memory at most | Limit |
|---|---:|---:|---:|
| each sandbox | 85 and 98 % of its one core | 143 MiB | 448 MiB |
| each agent | 5 to 7 % | 127 MiB | 160 MiB |
| judge-service | 9 % | 369 MiB | 448 MiB |
| PostgreSQL | 6 % | 206 MiB | 256 MiB |

"At most" counts the whole run with both parts. No container ran out of memory or was restarted.

## Noise

The same Python program eight times, test 10; then again beside eight containers that each run an endless loop. Two complete rounds:

| | Quiet, p50 | Quiet, longest | Busy, p50 | Busy, longest |
|---|---:|---:|---:|---:|
| Processor time, round one | 110 ms | 120 ms | 166 ms | 192 ms |
| Processor time, round two | 115 ms | 132 ms | 162 ms | 192 ms |
| Wall time, round one | 115 ms | 124 ms | 437 ms | 527 ms |
| Wall time, round two | 117 ms | 133 ms | 413 ms | 553 ms |

With all eight loops in **one** container the wall time only went from 114 to 180 ms: the kernel shares the processor between containers, so eight loops in one of them are a single neighbour.

## Fair order

From `./run.sh demo`: one person has sent thirty programs, then somebody else sends one. That one had its verdict after 0.5 seconds, the last of the thirty after 3.4 seconds.

## Attacks

`./run.sh attack` sends 16 hostile programs through the front door. Each got an ordinary verdict, and an honest program was accepted right after each of them. The slow compilation was stopped after 10.0 seconds of processor time.
