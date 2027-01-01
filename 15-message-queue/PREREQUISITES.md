# Prerequisites

| Tool | Version | Needed for |
|---|---|---|
| Docker with Compose | 4 GB for its virtual machine; this stack takes at most 1.5 GB of it | everything in `run.sh` except `test` |
| JDK | 25 | tests and the client library outside Docker |
| Node.js and Python 3 | any current version | only to render the documents |

Gradle comes with the wrapper (9.9.4). Ports 20501–20503 and 20510–20513 must be free; the container tests use 20551–20553. All are bound to this computer only.

Settings of a node are environment variables. Three have no default, and a node does not start without them: `QUEUE_CLIENT_SECRET`, `QUEUE_CLUSTER_SECRET`, `QUEUE_ADMIN_TOKEN`. The compose file contains values for local use.

| Variable | Default | Meaning |
|---|---|---|
| `QUEUE_ROLE` | `broker` | or `controller` |
| `QUEUE_ID` | from the host name | number of the broker |
| `QUEUE_HOST`, `QUEUE_EXTERNAL_HOST`, `QUEUE_EXTERNAL_PORT` | | address for other brokers, and for clients |
| `QUEUE_ZONE` | `zone-1` | copies of a partition go to different zones |
| `QUEUE_FLUSH` | `replicas` | `always` forces every append to disk before it counts |
| `QUEUE_ZERO_COPY` | `true` | `false` copies through the program, to compare |
| `QUEUE_BROKER_SESSION_MS` | 3000 | silence after which a broker counts as dead (controller) |
| `QUEUE_MAX_LAG_MS` | 2000 | how long a follower may be behind |
| `QUEUE_GROUP_SESSION_MS` | 6000 | silence after which a member of a group counts as dead |
