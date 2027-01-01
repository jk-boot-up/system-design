# Status

What was really run, and what was not. Times are local.

| Stage | State | Result |
|---|---|---|
| Unit tests, judge-service | run 2026-12-31 | 36 passed, 0 failed |
| Unit tests, runner | run 2026-12-31 | 61 passed, 0 failed |
| Container tests, judge-service (PostgreSQL) | run 2027-01-01 | 22 passed, 0 failed |
| Containment tests, runner (real sandbox image) | run 2027-01-01 after the repair of the hang | 18 passed, 2 failed; repaired, see below, next run open |
| Compose stack, smoke, attack script | run 2027-01-01 | passed twice, the second time with the repaired measurements; a last run with the final code is open |
| Load test | not run yet | |
| Kubernetes | not applied to a cluster | |

## The hang of the containment tests

The earliest run of `ContainmentIT` did not fail, it **hung for 4.4 hours** until somebody stopped it. The supervisor printed "Operation not permitted" in an endless loop while the client waited for an answer.

- **Likely cause:** the allow list of system calls named `accept4` but not `accept`, the call that Java makes on a socket file. The supervisor started, opened its socket, passed its own inspection, and could let nobody in.
- **Why it hung instead of failing:** three mistakes of ours on top of each other. The loop tried again at once and for ever; the client had no deadline; the tests had no time limit.
- **Repair:** `accept` is allowed (nothing else was opened). The supervisor waits longer after each failure and ends with exit code 71 after six. Every call of the client has a deadline. Every test has a time limit.
- **Kept from coming back:** `AcceptLoopTest`, `SandboxClientTest`, and `theSupervisorLetsPeopleInAgainAndAgain` in `ContainmentIT`.

## What the containment tests found after that

- **Shared memory was counted many times.** The process spawner was stopped for memory with 14 processes, so the limit of 64 was never reached and the test failed. The supervisor added up the resident memory of all processes, and after a fork they
  share nearly all of it. A correct program with several processes would have got a wrong `MEMORY_LIMIT`. Now the supervisor asks the container how much it grew. Three tests cover it, one of them with a hog that hides behind four children.
- **Wall times were always 0.** The launcher's `time` wrote nothing, and processor time silently came from the coarse watch in steps of 10 ms. The launcher now uses the shell's own clock and `times`, and a report without measurements breaks the run instead of counting as 0.
- **The compile bomb was none, twice.** The compiler refused the earliest sample at once as ambiguous, and the next one after 5.4 s as too long, by itself and below the limit of 8 s. The sample now has twelve such methods, which add up to far more than the limit.
