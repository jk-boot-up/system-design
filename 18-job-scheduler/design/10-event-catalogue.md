# 10 Event catalogue

The system has no broker. Two PostgreSQL notifications tell nodes that something changed. Both are hints: they may be lost, and nothing breaks.

| Channel | Payload | Sent by | Heard by | If it is lost |
|---|---|---|---|---|
| `job_changed` | job identifier | creating, changing or resuming a job | the owner of the shard, which sets or moves the timer | the regular load finds the job once it is 2 s overdue, at most 12 s late |
| `task_ready` | empty | firing, requested runs, a released child, a retried run | waiting claims on every node | the probe finds the task within 200 ms |

PostgreSQL sends a notification when the transaction commits, and joins equal ones of one transaction. A batch of 500 jobs is one `task_ready`. That matters, because committing with a notification takes a lock that is shared by the whole database server: thousands of notifying commits per second would queue up behind it.

The payload of `task_ready` is empty on purpose. A listener that is told *which* task is ready would be tempted to believe it. This one goes and looks.

After a broken connection the listener connects again and tells the trigger loop to read everything anew, because nobody knows what it missed.

## If others want to know about finished runs

Add an outbox: insert a row into `run_event` in the transaction that finishes the run, and let a small relay publish it. A notification would not do, because a customer's event must not get lost.
