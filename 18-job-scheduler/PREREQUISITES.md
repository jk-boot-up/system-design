# Prerequisites

| Needed | For |
|---|---|
| Docker with Compose, 1.5 GB of free memory for its virtual machine | the local stack, the integration tests |
| Java Development Kit 25 | building and testing outside Docker, `./run.sh load`, `./run.sh bench` |
| `bash`, `curl`, `python3` | the demo and the smoke test |

Gradle comes with the wrapper. The first build downloads about 100 MB of libraries.

Two settings have no default, and the scheduler refuses to start without them: `SCHEDULER_CLIENT_TOKENS` (`tenant:token,tenant:token`, tokens of 16
characters or more) and `SCHEDULER_WORKER_TOKEN`. Compose sets local values.

Host ports, all on `127.0.0.1`: PostgreSQL 20832, scheduler nodes 20881 and 20882, workers 20891 and 20892, demo target 20895.
