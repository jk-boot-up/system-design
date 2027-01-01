# Online judge

People send programs, the judge runs them and says whether they solve the problem. The input of this system is code from strangers, so the heart of it is a cage: a container without network, without rights and without anything worth stealing. Around it: a fair queue, tests shared out over several runners with one verdict, contests with a board
that freezes, and a collection of hostile programs that must all be contained.

**[Watch the animated walkthrough](design/walkthrough/index.html)** · [Design documents](design/README.md) · [Decision records](design/adr/README.md) · [Interview guide](design/16-interview-guide.md) · [Status](STATUS.md)

## Run it

```bash
./run.sh up       # build and start; then open http://localhost:21980
./run.sh demo     # the story in the terminal: verdicts, a hostile program, thirty programs against one
./run.sh attack   # every hostile sample through the front door, each followed by an honest program
./run.sh smoke    # the journey on the running stack: every verdict, a killed sandbox, a contest
./run.sh test     # unit tests and container tests; needs no running stack
./run.sh load     # the measurements in tests/performance/results.md
./run.sh down     # remove the containers and volumes of this system
```

See [PREREQUISITES.md](PREREQUISITES.md). The stack has memory limits of 1 920 MB in total.

## What is inside

| Folder | Holds |
|---|---|
| [`services/judge-service`](services/judge-service) | Java 25, Spring Boot 4.2: API, fair queue in PostgreSQL, verdicts, contests, search for copies, a small browser page |
| [`services/runner`](services/runner) | Java 25, plain JDK: the **agent** (network, no programs) and the **sandbox** (programs, no network), the launcher, the system call filter, the hostile samples |
| [`examples`](examples) | Programs that earn each verdict |
| [`deploy`](deploy) | Compose stack; Kubernetes base with a production overlay on gVisor |
| [`tests`](tests) | Journey, attacks, demo, load test with results |

Three pieces of code to read first:

- [`Cage.java`](services/runner/src/main/java/com/jkbootup/judge/runner/sandbox/Cage.java): one run from start to the last kill.
- [`TestPlan.java`](services/judge-service/src/main/java/com/jkbootup/judge/core/TestPlan.java): one verdict from many runners.
- [`FairShare.java`](services/judge-service/src/main/java/com/jkbootup/judge/core/FairShare.java): the fair order in two lines.

## What runs on this computer and what does not

| Topic | Here | Not here, and why | What stands in for it |
|---|---|---|---|
| Isolation | Container with nine walls | **gVisor and microVMs**: Docker Desktop offers only the runtime `runc`, and a microVM needs nested virtualisation with at least 128 MB more for each guest. The overlay in `deploy/k8s/overlays/prod` is rendered, never applied | The same image with the filter, and the supervisor's own inspection |
| Fleet | Two runners | **The 168 runners of a large contest**: at 608 MB for each that is 100 GB of memory; Docker has 4 GB here | Pretended runners in the load test, which show what judge-service can feed |
| Autoscaling | The plan is computed, tested and shown as a metric | **Adding machines**: there is one machine | `judge_runners_desired`, and `GET /api/v1/admin/queue` |
| Steady times | Processor time, repeated runs | **Cores for one program alone**: the virtual machine has 4 cores and shares them with everything else | A measurement with and without noise |
| Kubernetes | Both overlays render | **Applying them**: a cluster with its own memory needs does not fit beside the stack | Compose |
