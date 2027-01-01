# Runbooks

Commands are for the local stack, started in the folder of this system. `C` stands for `docker compose -f deploy/compose/compose.yaml`, and SQL runs with `$C exec postgres psql -U judge`.

## People wait for their verdicts

1. Look at the queue: `select kind, state, count(*), min(created_at) from run_task where state in ('QUEUED','LEASED') group by 1, 2;`
2. Nothing is leased although tasks wait: no runner claims. `curl localhost:21981/health` says `SANDBOX DOWN` if the sandbox is the reason; go to the next runbook.
3. Many are leased: the fleet is too small. Compare `judge_runners_desired` with the number of runners; if the autoscaler has reached its maximum, raise it.
4. One person fills the queue: the fair order already protects the others. Check that they really wait less before you do anything.

## A sandbox does not start

`$C logs sandbox-1` names the open wall.

| Message | Repair |
|---|---|
| `open wall: network` | `network_mode: none` is missing. In Kubernetes, set `JUDGE_PREFLIGHT_WAIVE=network` and make sure that the policy and the filter are in place |
| `open wall: seccomp` | The profile was not found or not applied |
| `open wall: shm` | `ipc: none` is missing, or the mount over `/dev/shm` |
| `open wall: memory` or `pids` | The limit is missing in the deployment |

**Never waive a wall to end an incident.** Contestants can wait; a host cannot be cleaned.

## Internal errors appear

1. `select s.id, s.user_id, t.attempt, t.runner from run_task t join submission s on s.id = t.submission_id where t.state = 'FAILED' order by t.id desc limit 20;`
2. One submission, many runners: that program kills sandboxes. Keep its source, read the kernel log of the runner nodes, and treat it as a possible break-out until it is explained.
3. Many submissions, one runner: a bad machine. Stop its agent; its tasks move to others after 15 seconds.
4. After the repair, judge the problem again.

## A test is wrong

1. Correct it: `PUT /api/v1/admin/problems/{slug}/tests/{no}` with the new expected output, and the input if that was wrong.
2. Judge again: `POST /api/v1/admin/problems/{slug}/rejudge`. The board repairs itself as the verdicts arrive.
3. Tell the contestants. Some of them changed a correct program because of the wrong verdict, and no software can give that time back.

A rejudge runs with half the weight of practice, so it does not hold up the contest. With thousands of submissions it takes a while; watch `judge_queue_tasks`.

## A runner must be repaired

`$C stop agent-1`. The agent finishes its task and claims no other. Then stop the sandbox. Without a clean stop the lease ends after 15 seconds and another runner repeats the task; nobody has to do anything.

## You suspect a break-out

1. Take the network away from the machine and keep it running. Do not log in with credentials that open anything else.
2. Stop all agents: submissions queue up and are not lost.
3. Change the runner token: it was in the agent's memory on that machine. Then restart judge-service and the agents with the new one.
4. Check results that this runner sent since the suspected time: `select * from run_task where runner = '…' and finished_at > '…';` and judge those submissions again.
5. Build new nodes from the image. Never clean an old one.

## The database is down

New submissions are answered with a server error, readiness turns off, and agents repeat a finished result for a few seconds before they give up. After the restart, open leases have run out and the tasks run again. Waiting people see their polls end and ask again. Nothing needs repair by hand; check that no submission older than
one hour is without a verdict.

## Starting over on this computer

`./run.sh down` removes the containers and volumes of this system only. `./run.sh up` creates the problems again from fixed seeds.
