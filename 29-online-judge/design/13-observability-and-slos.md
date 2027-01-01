# Observability and service level objectives

## What people are promised

| Objective | Target, over 28 days | Measured by |
|---|---|---|
| A submission is accepted | 99.9 % of requests without a server error | `http_server_requests_seconds_count{uri="/api/v1/submissions"}` by status |
| Accepting is fast | 99 % below 300 ms | the histogram of the same request |
| A contest verdict comes soon | 95 % below 30 s | `judge_time_to_verdict_seconds{lane="contest"}` |
| The judge does not fail | internal errors below 0.1 % of verdicts | `judge_verdicts_total{verdict="INTERNAL_ERROR"}` |
| No accepted submission is lost | all of them | submissions older than one hour without a verdict: must be 0 |

The last line is a query and not a ratio, because a single lost submission in a contest is an incident.

## Metrics

| Metric | From | Tells |
|---|---|---|
| `judge_queue_tasks` | judge-service | Tasks that wait |
| `judge_queue_oldest_seconds` | judge-service | Age of the oldest waiting task: the best single number for "do people wait?" |
| `judge_queue_running` | judge-service | Tasks with a lease |
| `judge_task_seconds` | judge-service | Average time of a task over two minutes |
| `judge_runners_desired` | judge-service | What the autoscaler should provide |
| `judge_task_retries_total` | judge-service | Leases that ran out and tasks that were given back |
| `judge_verdicts_total{verdict}` | judge-service | Mix of verdicts; a sudden wave of one kind points to a wrong test or a slow machine |
| `judge_runner_tasks_total{result}` | agent | Finished, refused, released, cancelled |
| `judge_runner_busy_seconds_total` | agent | Its rate is the share of time that the runner works |
| `judge_runner_sandbox_up` | agent | 0 while the sandbox does not answer |
| `judge_runner_blob_cache_bytes` | agent | Test data kept |

The gauges of the queue come from every node of judge-service with the same value, so take the maximum over the nodes, never the sum.

## Alerts

| Alert | Condition | Why it wakes somebody |
|---|---|---|
| People wait | oldest task above 60 s for 5 minutes | Runners are missing or stuck |
| The judge fails | an internal error during a contest | A contestant is affected right now |
| Runners lose tasks | retries above 1 % of tasks for 10 minutes | Machines die, or one program kills sandboxes |
| Sandbox stays down | `judge_runner_sandbox_up == 0` for 5 minutes | Often exit code 78: a wall of the cage is missing after a change |
| Verdicts look odd | time limits above twice their usual share for 15 minutes | Slow machines punish correct programs |

Processor load of the runners is no alert. A runner at 100 % is a runner that works.

## Logs

judge-service writes structured logs when `LOG_FORMAT=ecs` is set. Lost leases and returned tasks are logged with task, attempt and runner. **Programs, inputs and outputs are never logged**: they belong to the contestants, and a program could write forged log lines. The sandbox logs its
start, the reason when it refuses to start, and the reason when it leaves.

## Following one submission

Its id leads to the rows in `run_task` (which runner, which attempt, when), and from there to the results of each test with processor time, wall time and number of runs. A wall time far above the processor time on one runner and not on others means a noisy machine.

## Known programs as probes

Every few minutes, a scheduled job should send one program with a known verdict of each kind and compare. It finds what metrics cannot: a broken checker, a compiler with a new behaviour, or a machine on which correct programs run out of time. The programs are in `examples/`; the job itself is not part of this
folder.
