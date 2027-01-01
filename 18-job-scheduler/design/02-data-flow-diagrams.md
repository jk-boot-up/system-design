# 02 Data flow

## From definition to effect

```mermaid
flowchart LR
  C[Job owner] -->|"definition, up to 256 KiB"| A[API]
  A -->|job, job_task| D[(PostgreSQL)]
  D -->|"id, shard, fire time (next 60 s)"| W[Timing wheel]
  W -->|ids that are due| F[Firing transaction]
  F -->|job_run, task_run, next fire time| D
  D -->|"payload, attempt, token"| K[Worker]
  K -->|effect, token, effect key| T[Target]
  K -->|outcome, error text| D
  D -->|runs, attempts| C
```

Three things are worth noticing.

- **Payloads stay out of the wheel.** A timer holds an identifier, a shard number and a time. A million timers are a matter of 100 megabytes and not of gigabytes.
- **The definition is copied when it fires.** The task row has its own payload and limits. An owner who changes the job at noon does not change the run that started at eleven.
- **The outcome goes back, the result does not.** The scheduler stores whether it worked and up to 2000 characters of error text. Results belong to the target.

## Control data

```mermaid
flowchart LR
  N1[Node] -->|"alive, every 3 s"| L[(scheduler_node)]
  N1 -->|"renew, take, give back"| S[(shard_lease)]
  L -->|number of live nodes| N1
  S -->|epochs| N1
  D[(PostgreSQL clock)] -->|"time, 5 samples every 3 s"| N1
  D -->|"job_changed, task_ready"| N1
```

## What is personal or secret

Payloads can hold anything the owner puts there. They are visible to the owner's tenant and to every worker. Error texts come from handlers and can repeat parts of the input. Both are deleted with the history after seven days. Access tokens are kept in memory as hashes only.
