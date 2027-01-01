# Capacity and performance

## The estimate

**People and requests.** A contest of two hours with 20 000 people who send 5 programs each:

- 20 000 × 5 = 100 000 submissions in 7 200 s = **14 a second** on average; three times that in the busiest minutes: **42 a second**.
- Every person looks at the board every 10 seconds: 20 000 ÷ 10 = **2 000 requests a second** for the same page. Computed once a second on each node, that is 3 computations a second with three nodes.
- Waiting for a verdict costs one long poll for each open submission, which is a parked virtual thread and no database connection.

**Runners.** One submission makes 1 + 10 ÷ 5 = 3 tasks. Measured below, one runner finishes @PERRUNNER@ submissions a second, so one submission takes @RSEC@ runner-seconds. At the peak: 42 × @RSEC@ = **@NEED@ runners**. Problems with larger tests need more: at 4 runner-seconds it is 42 × 4 = 168. Plan with the larger number.

**Memory and machines.** A runner has limits of 160 + 448 = 608 MB and one core for the sandbox. 168 runners need 168 cores and 168 × 608 MB ≈ 100 GB, for example 6 machines with 32 cores and 64 GB each, with a little air.

**Storage.** Source 2 KB, three task rows and ten result rows 2 KB: 4 KB for a submission. 100 000 × 4 KB = 400 MB for a contest. At 10 million submissions a year: 40 GB.

**Bandwidth.** Test data is fetched once for each runner and then kept: 168 runners × 5 problems × 5 MB = 4.2 GB at the start of a contest. Spread over the first minute that is 70 MB a second, and the largest load on the network of the whole contest. Let the runners fetch it before the start.

## Measured on this computer

Apple silicon notebook with 8 GB, Docker with 4 processors and 4 GB, shared with other work. Commands, dates and full tables are in [results.md](../tests/performance/results.md).

| What | Result |
|---|---|
| judge-service and PostgreSQL with 16 pretended runners | **@SUBS@ submissions accepted a second**, **@TASKS@ tasks finished a second** |
| Accepting a submission under that load | p50 @IP50@ ms, p95 @IP95@ ms, p99 @IP99@ ms |
| Two real runners, 6 people | **@REAL@ submissions**, @TESTS@ tests a second |
| From sending to the verdict with real runners | p50 @VP50@ ms, p95 @VP95@ ms, p99 @VP99@ ms |
| Accepting while only real runners work | p50 @AP50@ ms, p99 @AP99@ ms |
| One program beside thirty of somebody else | verdict after @ANA@ s; the last of the thirty after @GREG@ s |

**The sandboxes are the bottleneck.** In the run with real runners each sandbox used about 90 % of its one core, while judge-service and PostgreSQL stayed near 10 % and 5 %. This is the healthy picture: the expensive part is the part that can be multiplied.

With pretended runners the limit moves to judge-service and PostgreSQL. One submission there costs about ten small transactions: one to accept, three claims, three results, and some reads. All of it, the load generator included, shares four processors.

## Noise

The same program, test 10, eight runs, on a quiet computer and beside eight endless loops in another container:

| | Quiet, p50 | Busy, p50 | Busy, largest |
|---|---|---|---|
| Processor time | @QCPU@ ms | @NCPU@ ms | @NCMAX@ ms |
| Wall time | @QWALL@ ms | @NWALL@ ms | @NWMAX@ ms |

@NOISETEXT@ See [decision record 0005](adr/0005-processor-time.md).

## Where the time of a verdict goes

- **Starting.** Each test is a new process. A Java virtual machine needs a few tenths of a second of a core before the program does anything; Python much less. This is why Java takes longer above, although it calculates faster.
- **Compiling.** One more start, and the compiler runs for about half a second of processor time for a small Java program.
- **Cleaning.** After each test at least one look through `/proc`, and a kill if anything is left.
- **Messages.** Three claims and three results, a few milliseconds each.

Ideas with their price: a virtual machine with a snapshot of the started compiler saves most of a compilation but needs work for every new version; running several tests in one process saves starts but lets one test influence the next, so it was not done.

## At ten times the size

420 submissions a second. That is more than what was measured here for one small database, so:

1. Runners: 1 680. Only money, if the cloud has them. Ask for them before the contest.
2. The queue: one queue table for each contest, in its own database if needed. Nothing joins across contests.
3. `NOTIFY` holds a lock at each commit. Replace it by a short poll in each node, which hands the tasks to the waiting agents.
4. Results in batches: an agent reports five tests in one message already; now insert them in one statement.
5. Test data from an object store with a cache in each zone.

## At a hundred times the size

4 200 submissions a second is more than any contest known to us; it would be a worldwide exam. Then the unit is a **cell**: one judge-service, one database and one fleet for some tens of thousands of people, and a thin layer in front that knows which cell a contest lives in. Boards are merged from the cells once a second. The isolation does not change with the size.
Only the number of cages does.
