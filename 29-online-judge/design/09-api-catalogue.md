# API catalogue

People call `/api/v1` with a signed token. Agents call `/internal/v1` with the runner token. Neither token opens the other side. Errors are RFC 9457 problem documents; `type` is `urn:online-judge:<code>`.

## People

| Call | Answer |
|---|---|
| `POST /api/v1/dev/token` `{userId}` | A token. Only with `JUDGE_DEV_TOKENS=true`; stands in for a login service |
| `GET /api/v1/problems`, `GET /api/v1/problems/{slug}` | Statement, samples, limits for each language |
| `POST /api/v1/submissions` | 202 with `Location`; 200 if the key was used for the same program before |
| `GET /api/v1/submissions/{id}?wait=0..20` | The submission; with `wait` the answer comes when the verdict is there |
| `GET /api/v1/submissions` | Your last 20 |
| `PUT /api/v1/contests/{id}/registration` | 204, also when repeated |
| `GET /api/v1/contests/{id}/scoreboard` | The public board, at most one second old |

```http
POST /api/v1/submissions
Authorization: Bearer YW5h.1767270000.…
Idempotency-Key: 5f0c…

{"problem": "tide-marks", "language": "PYTHON", "source": "…", "contestId": 3}
```

| Status | Code | Meaning |
|---|---|---|
| 401 | `unauthorized` | No valid token |
| 403 | `not-registered` | Register for the contest before you submit |
| 404 | `not-found` | Does not exist, or belongs to somebody else; the answer does not say which |
| 409 | `contest-closed`, `not-in-contest` | Outside the contest |
| 413 | `source-too-large` | More than 65 536 bytes |
| 422 | `idempotency-key-reused` | The key was used for a different program |
| 429 | `too-many-pending` | Too many waiting submissions; `Retry-After` is set |

## Administrators

| Call | Does |
|---|---|
| `POST /api/v1/contests` | Creates a contest with start, end, freeze and problems |
| `GET /api/v1/admin/contests/{id}/scoreboard` | The real board, also during the freeze |
| `DELETE /api/v1/admin/contests/{id}/freeze` | Reveals the final board; only after the end |
| `GET /api/v1/admin/contests/{id}/similarity?threshold=0.6` | Pairs of accepted programs that look alike |
| `PUT /api/v1/admin/problems/{slug}/tests/{no}` | Corrects a test |
| `POST /api/v1/admin/problems/{slug}/rejudge` | Judges all submissions of the problem again |
| `GET /api/v1/admin/queue` | Waiting and running tasks, age of the oldest, desired runners |

## Agents

| Call | Answer |
|---|---|
| `POST /internal/v1/tasks/claim` `{runner, waitSeconds}` | 200 with a task, or 204 when there was none for that long |
| `GET /internal/v1/blobs/{sha256}` | Test data, may be kept for ever |
| `POST /internal/v1/tasks/{id}/heartbeat` `{attempt}` | 204, or 409: stop working on it |
| `POST /internal/v1/tasks/{id}/result` | 204, also when repeated; 409 when the attempt is over; 422 when incomplete |
| `POST /internal/v1/tasks/{id}/release` | The runner could not do it; somebody else tries at once |

## Between agent and sandbox

A byte for the operation, then fields with a length in front: `PING`, `COMPILE`, `LOAD`, `RUN`. One conversation at a time; hanging up makes the supervisor kill and wipe everything. No field may be longer than 16 MB, and the length is checked before memory is
reserved.
