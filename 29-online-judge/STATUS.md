# Status

Everything below was run on 2 January 2027 on the computer described in [results.md](tests/performance/results.md).

| Stage | State |
|---|---|
| judge-service, unit tests and PostgreSQL in a container | 58 tests, 0 failed |
| runner, unit tests and the real sandbox with hostile programs | 93 tests, 0 failed |
| Stack of two runners, smoke test | Passed, with one sandbox killed in the middle |
| 16 attacks through the front door | All contained; an honest program passed after each |
| Load test | 3.7 real submissions a second with two runners; 351 tasks a second with pretended ones |
| Documents, decisions, animation | Done |

The sandbox runs on both kinds of processor: ARM (this computer) and Intel/AMD (the test machines of GitHub). The system call filter at first named only the calls that ARM uses, and the sandbox did not start on the other kind; `SeccompProfileTest` now compares both names of each call.

## Known limits

- The cage is a container, not a virtual machine. A hole in the Linux kernel would be a hole in the cage; [security](design/12-security-design.md) says what to add for strangers on the internet.
- Kubernetes files are rendered and checked, not applied to a cluster.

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
- **The compile bomb was none, twice.** The compiler refused the earliest sample at once as ambiguous, and the next one after 5.4 s as too long, by itself and below the limit of 8 s. Twelve of them did not help either. The sample is now a ladder of interfaces that each extend both below. It has no mistake, it would take a minute or two, and it is stopped after 10 seconds of processor time.
