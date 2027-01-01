# 09 API catalogue

Errors have the content type `application/problem+json` (RFC 9457) and a stable `type`. All times are ISO 8601. Unknown fields are refused, because a misspelled `misfirePolcy` that is silently ignored is found out in the wrong night.

## For job owners, with a client token

| Call | Does | Repeating it |
|---|---|---|
| `PUT /v1/jobs/{name}` | creates or replaces a job | same result; an unchanged schedule keeps its next fire time |
| `GET /v1/jobs/{name}` | one job with its tasks | |
| `GET /v1/jobs?after=&limit=` | page of jobs by name, without tasks | |
| `DELETE /v1/jobs/{name}` | deletes the job and its history | 204 again |
| `POST /v1/jobs/{name}/pause`, `/resume` | stops and continues firing | no change |
| `POST /v1/jobs/{name}/runs` | runs now; needs `Idempotency-Key` | 200 with the same run instead of 201 |
| `GET /v1/jobs/{name}/runs?limit=` | latest runs | |
| `GET /v1/runs/{id}` | run, tasks, attempts | |
| `POST /v1/runs/{id}/cancel` | stops everything that has not ended | no change |
| `POST /v1/runs/{id}/retry` | continues a failed run | no change while it is active |
| `POST /v1/schedules/preview` | the next fire times of an expression | |
| `GET /v1/cluster` | nodes, shards, wheel, queue depth | |

A job with everything in it:

```json
{
  "cron": "30 2 * * *", "zone": "Europe/Berlin",
  "misfirePolicy": "FIRE_ONCE", "misfireGraceMs": 5000, "maxCatchUp": 24,
  "allowOverlap": false, "spreadMs": 600000, "priority": 5,
  "tasks": [
    { "key": "extract", "handler": "record", "payload": { "resource": "raw" }, "timeoutMs": 600000 },
    { "key": "report", "handler": "record", "payload": { "resource": "report" }, "dependsOn": ["extract"],
      "maxAttempts": 5, "backoffBaseMs": 1000, "backoffCapMs": 60000 }
  ]
}
```

Everything except `tasks` and `handler` has a default. Use `"runAt": "2027-01-01T09:00:00Z"` for one moment. With neither `cron` nor `runAt` the job runs on request only.

## For workers, with the worker token

| Call | Request | Answer |
|---|---|---|
| `POST /v1/tasks/claim` | `workerId`, `handlers`, `max` (1–100), `waitMs` (0–20000) | `leaseMs` and tasks, each with `taskId`, `fencingToken`, `payload`, `attempt`, `timeoutMs`, `scheduledFor` |
| `POST /v1/tasks/heartbeat` | `workerId`, `tasks`: list of `taskId` and `fencingToken` | `held`: the tasks that are still yours. **Stop all others.** |
| `POST /v1/tasks/{id}/end` | `fencingToken`, `outcome`, `error` | 204; the same end again is 204 too |

Outcomes: `SUCCEEDED`, `FAILED` (try again if attempts are left), `FAILED_FOR_GOOD`, `RELEASED` (hand back, not counted).

A claim whose answer is lost on the way leaves tasks with a worker that does not know it. Nothing special happens: no heartbeat comes, the lease runs out, and the task is claimed again. It costs one attempt.

## Errors

| Status | type | When |
|---|---|---|
| 400 | `about:blank` | not JSON, or an unknown field |
| 401 | `urn:problem:scheduler:unauthorized` | wrong or missing token, or the wrong kind |
| 404 | `…:not-found` | also for things of another tenant |
| 409 | `…:lease-lost` | the attempt is over; drop the work |
| 409 | `…:not-failed` | retry of a run that has not failed |
| 409 | `…:job-limit` | too many jobs |
| 413 | `…:too-large` | body over 256 KiB |
| 422 | `…:invalid-request` | understood, but wrong; the text says what |
| 503 | `…:store-unavailable` | the database is away; repeat after `Retry-After` |

## For operators

`GET /` is the dashboard. `/actuator/health/liveness`, `/actuator/health/readiness` and `/actuator/prometheus` need no token and must not be reachable from outside. Workers have `/healthz` and `/metrics`.
