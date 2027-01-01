# 13 Observability and service levels

## What we promise

| Objective | Measured by | Target |
|---|---|---|
| A producer can write | share of `PRODUCE` requests without a final failure, seen by clients | 99.99 % per month |
| It is quick | `queue_produce_seconds`, 99th percentile with `acks=all` | below 25 ms at the planned load |
| Nothing confirmed is lost | `trial`, run all the time against a small topic of its own | 0 |
| Consumers are not behind because of us | end-to-end time of the same test topic, 99th percentile | below 100 ms |

99.99 % is 4.3 minutes per month. One broker that dies costs its partitions about 10 seconds with the cluster's settings (9 s session), and only a third of the partitions with three brokers. Failovers therefore use up
little of this budget; a controller that stays away during a broker failure would use up all of it.

**A burst is not an incident.** A growing lag is what a queue is for. It becomes a problem when the lag, divided by the speed at which it shrinks, is longer than the messages are kept.

## Metrics of a broker

| Metric | Read it as |
|---|---|
| `queue_under_replicated_partitions` | above 0 for minutes: a broker is missing or too slow. **The first number to look at** |
| `queue_offline_partitions` | above 0: somebody cannot write now |
| `queue_controller_silence_seconds` | above 5: the controller is away; the next failure of a broker will not be handled |
| `queue_produce_seconds` | with `acks=all` it contains the followers: a slow disk anywhere shows here |
| `queue_duplicate_batches_total` | grows after a failover; grows all the time: answers get lost or time out |
| `queue_request_bytes_held` | near 64 MB: clients are being slowed down |
| `queue_log_end` minus `queue_high_watermark` | messages that are not committed yet; normally close to 0 |
| `queue_produced_bytes_total`, `queue_fetched_bytes_total`, `queue_replicated_bytes_total` | the traffic; fetched divided by produced is the number of groups that read everything |
| `queue_partitions_led` | should be about equal on all brokers |
| `queue_log_bytes` | together with the size of the disk: how many days are left |
| `queue_requests_total{api}` | a jump in `METADATA`: clients are searching for leaders |

The lag of a group is not a metric of the broker, because it is the difference between two numbers on two brokers. `queue group NAME` computes it.

## Alerts

| Alert | Condition | Somebody gets up at night? |
|---|---|---|
| Partition offline | `queue_offline_partitions > 0` for 30 s | yes |
| Copies missing | `queue_under_replicated_partitions > 0` for 10 min | yes: the next failure stops writing |
| Controller silent | `queue_controller_silence_seconds > 30` | yes |
| Disk full in 3 days | from the growth of `queue_log_bytes` | no, next morning |
| Lag will reach the retention time | from `queue group` | the owner of the group |

One alert per cause. When a broker dies, its silence, the missing copies and the slow producers are the same event; only the missing copies ring.

## Logs

One JSON object per line. What is worth reading: every election (`leader 1 -> 2, epoch 6`), every change of an in-sync set, every cut of a log (`cuts 3 messages`), and one line that must never appear: `cuts committed messages`. If
it does, a promise was broken; keep the disks and start from there.
