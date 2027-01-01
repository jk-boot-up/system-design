# 08 Class diagrams

## scheduler-service

```mermaid
classDiagram
  class SchedulerNode { start(); close(); ownedShards() }
  class TriggerLoop { turn(); jobChanged(id); reloadAll() }
  class ShardManager { round(); owned(); leave() }
  class ReadySignal { version(); signal(); await(seen, limit) }
  class HierarchicalTimingWheel~T~ { schedule(deadline, value); cancel(timer); advanceTo(now, sink) }
  class FireStore { upcoming(shards, from, to); fire(node, epochs, ids); trigger(job, key) }
  class TaskStore { claim(); heartbeat(); end(); reap(); cancel(); retry() }
  class ShardStore { heartbeat(); renew(); acquire(); release() }
  class DbClock { sync(); millis(); wallSkewMillis() }
  class MisfirePlanner { plan(schedule, due, now, policy, grace, max)$ }
  class Schedule { <<sealed>> next(after) }
  class CronExpression { parse(text)$; next(after, zone) }
  class AttemptEnd { <<enum>> apply(attempt, max, backoff, random) }
  class Dag { layers(); descendants(task) }
  SchedulerNode --> TriggerLoop
  SchedulerNode --> ShardManager
  SchedulerNode --> ReadySignal
  TriggerLoop --> HierarchicalTimingWheel
  TriggerLoop --> FireStore
  TriggerLoop --> DbClock
  ShardManager --> ShardStore
  FireStore --> MisfirePlanner
  MisfirePlanner --> Schedule
  Schedule --> CronExpression
  TaskStore --> AttemptEnd
  TaskStore --> Dag
```

`core` has no import from Spring or JDBC. It gets time and randomness as arguments. `store` has all the SQL and all transactions. `node` has the threads. `api` has HTTP. Each may use the ones before it, never the ones after.

## worker-service

```mermaid
classDiagram
  class Worker { start(); drain(limit); beat() }
  class Scheduler { <<interface>> claim(); heartbeat(); end() }
  class HttpScheduler
  class Handler { <<interface>> run(task) }
  class FencedStore { put(resource, value, effectKey, token); get(resource) }
  class TargetServer
  Worker --> Scheduler
  Worker --> Handler
  HttpScheduler ..|> Scheduler
  TargetServer --> FencedStore
```

The interface `Scheduler` exists for the tests: a scheduler made of lists that loses answers and takes leases away on command.
