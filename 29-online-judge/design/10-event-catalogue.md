# Events

There is no message broker. Two PostgreSQL notifications wake up waiters; both are **hints**, sent when the transaction commits, and carry no state.

| Channel | Payload | Sent when | Heard by | If it is lost |
|---|---|---|---|---|
| `judge_task` | empty, or the number of the chunk | A task enters the queue or returns to it | Every judge-service node; wakes one waiting claim | The claim looks by itself after at most one second |
| `judge_verdict` | id of the submission | A verdict is written | Every node; wakes the long polls for that submission | The poll looks by itself after at most two seconds |

PostgreSQL merges equal notifications of one transaction into one. A fan-out of three chunks therefore sends three different payloads, so that three runners wake up.

A notification takes a lock across the database while its transaction commits. At a few hundred commits a second this does not show; at many thousands it would, and then a broker or a short poll replaces it. The reasons for starting this way are in
[decision record 0003](adr/0003-queue-in-postgresql.md).

## The task as a message

If the queue were a broker, this would be the message. Today it is a row:

```json
{"taskId": 7, "attempt": 1, "kind": "RUN", "submissionId": 3, "language": "PYTHON", "files": {"main.py": "…"},
 "limits": {"cpuMillis": 1700, "wallMillis": 7100, "memoryMb": 64, "outputBytes": 1000000, "processes": 64},
 "checker": {"type": "TOKENS", "epsilon": 0}, "tests": [{"no": 6, "input": "9c1f…", "expected": "07aa…"}]}
```
