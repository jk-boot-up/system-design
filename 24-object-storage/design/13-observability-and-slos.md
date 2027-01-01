# Observability and objectives

## Objectives

| Objective | Target | Measured by |
|---|---|---|
| Availability of requests | 99.95% over 30 days without 5xx | `http_server_requests_seconds_count` by status |
| Small reads | 99% below 100 ms | `objects_requests_seconds` with `op="get_object"`, objects below 128 KiB |
| Back to full strength | 99% of repair tasks done within 1 hour | `objects_repairs_waiting` |
| Wrong bytes delivered | none | client checksums; every single case is an incident |

99.95% leaves 21.6 minutes per month. Durability has no error budget: one lost object is an incident, whatever the percentage.

## Signals of the gateway (port 8081, `/actuator/prometheus`)

| Metric | What it says |
|---|---|
| `objects_requests_seconds` | count and time per operation |
| `objects_nodes_up` | how many nodes are up |
| `objects_repairs_waiting` | shards that are missing now |
| `objects_repairs_lowest_margin` | **the most important number**: how many more losses the weakest stripe survives; 99 when nothing waits |
| `objects_reads_degraded_total`, `objects_reads_hedged_total` | reads that needed the code; reads that did not wait for a slow node |
| `objects_shards_bad_total` | damaged or missing shards that a read found |
| `objects_stripes_incomplete_total` | writes confirmed with fewer than all shards |
| `objects_stripes_weak_spread_total` | stripes with too many shards in one zone |
| `objects_node_errors_total` | failed calls by node: shows the sick one |
| `objects_gc_waiting` | deletes that nodes have not done yet |

## Signals of a storage node (port 9000, `/metrics`)

`node_shards`, `node_volume_bytes`, `node_dead_bytes`, `node_capacity_bytes`, `node_corrupt_shards`, `node_fsync_total`, `node_reclaimed_bytes_total`, `node_request_seconds` by operation, and `node_writes_disabled`, which becomes 1 after a disk error.

## Alerts

| Alert | Condition | Urgency |
|---|---|---|
| A stripe hangs by a thread | `objects_repairs_lowest_margin <= 0` | wake somebody |
| Repairs stand still | waiting > 0 and not falling for 30 min | wake somebody |
| Three nodes silent | `objects_nodes_up` two below the target or worse | wake somebody |
| Writes off on a node | `node_writes_disabled == 1` | today |
| Disk above 80% | `node_volume_bytes / node_capacity_bytes > 0.8` | this week: buying takes time |
| More damage than usual | corrupt shards on one node rising | today: the disk is dying |

## Logs

The gateway writes structured logs with `LOG_FORMAT=ecs`; the node writes one JSON object per line. Keys of objects are not logged, because they can contain names of people; shards are logged by blob id. Blob ids lead back to the object through
the table `object_part`.
