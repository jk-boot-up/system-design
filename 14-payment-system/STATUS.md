# Status

What was really run, on an Apple M-series laptop with 8 GB of memory, Docker with 4 processors and 4 GB.

| Stage | Result |
|---|---|
| Code compiles | done |
| Unit and container tests | 96 run, 2 failed, both in the outbox tests; cause fixed (without a broker the relay waited three seconds for each row and not once), repeat pending |
| Compose stack, smoke, load | written, not run yet |
| Documents, animation | not written yet |
