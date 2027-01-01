# Job scheduler

A distributed job scheduler: cron jobs, one-off jobs and graphs of tasks, fired on time by exactly one of several equal nodes, and carried out by workers that are allowed to die in the middle.

The hard parts are built by hand and can be watched: a **hierarchical timing wheel**, **leases with epochs** instead of a leader, **fencing tokens** against workers that wake up too late, a **cron parser with written rules for the night the clocks change**, and **misfire policies** for the times that were missed.

Java 25, Spring Boot 4.2 for the scheduler, plain JDK for the worker, PostgreSQL 18.

| Read | What for |
|---|---|
| [Animation](design/walkthrough/index.html) | nine short stories with narration: a job on time, inside the wheel, a frozen worker, a dead node, … |
| [Specification](design/SPEC.md) | what it does and what it promises |
| [Design documents](design/README.md) | from the high-level design to runbooks |
| [Decision records](design/adr/README.md) | why this and not that |
| [Interview guide](design/16-interview-guide.md) | how to explain it in 45 minutes |
| [Status](STATUS.md) · [Prerequisites](PREREQUISITES.md) · [Load test results](tests/performance/results.md) | what was run, and what you need |

## Run it

```bash
./run.sh up      # build and start: PostgreSQL, two schedulers, two workers, a target system (1.4 GB)
./run.sh demo    # the story in the terminal; kills and freezes containers, takes about two minutes
./run.sh test    # unit and container tests, then the smoke test on the stack (started if needed)
./run.sh load    # 5000 jobs due at one instant, then a steady stream
./run.sh bench   # the timing wheel next to a heap and the JDK's scheduler; needs no stack
./run.sh down    # stop and delete everything
```

`up` prints the address of a dashboard. It shows the wheel turning, who owns which shard, and what waits. Stop a node with `docker compose -f deploy/compose/compose.yaml kill scheduler-1` and watch its shards change colour.

Your own job:

```bash
curl -X PUT localhost:20881/v1/jobs/hello -H 'Authorization: Bearer local-client-token-demo' -H 'Content-Type: application/json' \
  -d '{"cron":"*/10 * * * * *","tasks":[{"handler":"record","payload":{"resource":"hello","value":"good morning"}}]}'
curl localhost:20895/records/hello
```

## What is in the folder

```
18-job-scheduler/
├─ run.sh                       the one command
├─ services/scheduler-service/  API, timing wheel, shards, firing, queue, dashboard
├─ services/worker-service/     worker and demo target, without a framework
├─ deploy/compose, deploy/k8s   local stack; base and two overlays for a cluster
├─ tests/e2e, tests/performance smoke test and load test
└─ design/                      documents, decision records, animation
```

## What runs on this computer and what does not

| | Here | Why not more, and what stands in for it |
|---|---|---|
| Two schedulers, two workers, crashes, freezes, takeovers | yes | real containers, really killed and paused |
| A node with a wrong clock | yes | containers share the clock of their host, so the ten minutes are added by a setting (`WALL_CLOCK_ERROR`) at the place where the service reads its own clock |
| A change of the clocks | yes, as calculation | tests and `/v1/schedules/preview` use the real rules for given dates; nobody has to wait until March |
| 100 million executions a day | **no** | that is 1157 per second on average and about 12,000 at full hours, on a database server with its own fast disks. Here the database has 320 MB and shares four cores with everything else. The load test measures one burst; [14](design/14-capacity-and-performance.md) does the arithmetic |
| 10 million jobs | **no** | about 6 GB of rows and indexes. The wheel is measured with a million timers instead |
| Several cells, several regions | **no** | one cell already uses 1.4 GB; described in [14](design/14-capacity-and-performance.md) and [03](design/03-deployment.md), without code |
| Kubernetes | files only | the overlays render and are checked for that; a local cluster would need about 1 GB on top of the stack |
