# Measured results

Apple M2, 8 cores, 8 GB, macOS; Docker with 4 processors and 4 GB; Java 25.0.1; 1 January 2027. No other builds were running; the desktop was in normal use. Two engines, the gateway, PostgreSQL and the load generator share the four processors and one disk.

A latency runs from the moment at which an order was *planned* to the answer that is stored on both nodes, so a generator that falls behind cannot hide a delay. Half of the commands are orders, half are cancels.

## The whole path

`./run.sh load`, on a stack that had just passed the smoke test:

```
Darwin arm64, load average 6.84 6.33 5.93, Docker: 4 CPUs, 4123820032 bytes
--- 2000 15 4
plan: 2000 commands/s, 4 members, 5 s of warm-up, then 15 s measured
sent: 20400 orders + 19600 cancels in 20.0 s, warm-up included = 2000 commands/s
answered: 20400 of 20400 orders, 6352 trade reports, 0 refused
order until durable answer: n=14997 p50=4456.4us p95=20.4ms p99=86.0ms p99.9=142.6ms max=165.6ms
inside the primary since its start, door to outcome quantile="0.5": 4.7 ms
inside the primary since its start, door to outcome quantile="0.95": 163.6 ms
inside the primary since its start, door to outcome quantile="0.99": 352.3 ms
inside the primary since its start, door to outcome quantile="0.999": 637.5 ms
--- 20000 15 4
plan: 20000 commands/s, 4 members, 5 s of warm-up, then 15 s measured
sent: 200421 orders + 199579 cancels in 20.0 s, warm-up included = 19994 commands/s
answered: 200421 of 200421 orders, 64588 trade reports, 0 refused
order until durable answer: n=149759 p50=14.7ms p95=327.2ms p99=385.9ms p99.9=402.7ms max=412.4ms
inside the primary since its start, door to outcome quantile="0.5": 12.1 ms
inside the primary since its start, door to outcome quantile="0.95": 276.8 ms
inside the primary since its start, door to outcome quantile="0.99": 377.5 ms
inside the primary since its start, door to outcome quantile="0.999": 402.7 ms
--- 0 10 4
plan: as fast as possible, 512 orders under way per member, 4 members, 5 s of warm-up, then 10 s measured
sent: 407484 orders + 405084 cancels in 15.3 s, warm-up included = 53283 commands/s
answered: 407484 of 407484 orders, 98847 trade reports, 0 refused
order until durable answer: n=249966 p50=55.6ms p95=146.8ms p99=293.6ms p99.9=384.6ms max=384.6ms
inside the primary since its start, door to outcome quantile="0.5": 38.8 ms
inside the primary since its start, door to outcome quantile="0.95": 163.6 ms
inside the primary since its start, door to outcome quantile="0.99": 343.9 ms
inside the primary since its start, door to outcome quantile="0.999": 385.9 ms
--- history: 1817073 events late when the load ended; caught up in 60.1 s = 30170 events/s
--- both nodes after all this
{"node":"engine-a","role":"STANDBY","epoch":2,"last":1256690,"durable":1256690,"committed":1256690,"events":0,"standbyInSync":false,"waitsForStandby":false,"checkpoint":1256448,"digest":"56e68996807cf174","recoveryMs":196,"replayed":16}
{"node":"engine-b","role":"PRIMARY","epoch":2,"last":1256690,"durable":1256690,"committed":1256690,"events":2481616,"standbyInSync":true,"waitsForStandby":true,"checkpoint":1256448,"digest":"56e68996807cf174","recoveryMs":276,"replayed":0}
--- inside the primary (engine-b), since its start
# HELP exchange_commands_total Commands sequenced or followed
# TYPE exchange_commands_total counter
exchange_commands_total 1256690
# HELP exchange_journal_batches_total Forced writes
# TYPE exchange_journal_batches_total counter
exchange_journal_batches_total 15847
exchange_matching_seconds{quantile="0.5"} 1.151E-6
exchange_matching_seconds{quantile="0.95"} 9.983E-6
exchange_matching_seconds{quantile="0.99"} 7.5775E-5
exchange_matching_seconds{quantile="0.999"} 0.001114111
exchange_matching_seconds_count 1256674
exchange_matching_max_seconds 0.090827834
exchange_journal_force_seconds{quantile="0.5"} 0.001638399
exchange_journal_force_seconds{quantile="0.95"} 0.007864319
exchange_journal_force_seconds{quantile="0.99"} 0.016777215
exchange_journal_force_seconds{quantile="0.999"} 0.041943039
exchange_journal_force_seconds_count 15847
exchange_journal_force_max_seconds 0.125831708
exchange_order_seconds{quantile="0.5"} 0.038797311
exchange_order_seconds{quantile="0.95"} 0.163577855
exchange_order_seconds{quantile="0.99"} 0.343932927
exchange_order_seconds{quantile="0.999"} 0.385875967
exchange_order_seconds_count 1256674
exchange_order_max_seconds 0.700417501
same digest on both nodes at command 1256448
```

Lines with "since its start" also contain the first seconds after the start, when nothing is compiled yet.

## With and without the gateway

The same generator on a fresh stack. The gateway writes the history into PostgreSQL; for the last two runs it was stopped.

```
=== A warm 2000
plan: 2000 commands/s, 4 members, 5 s of warm-up, then 15 s measured
sent: 20400 orders + 19600 cancels in 20.0 s, warm-up included = 2000 commands/s
answered: 20400 of 20400 orders, 6596 trade reports, 0 refused
order until durable answer: n=14992 p50=5767.2us p95=29.9ms p99=55.6ms p99.9=79.7ms max=88.5ms
=== B calm again, warm
plan: 2000 commands/s, 4 members, 5 s of warm-up, then 15 s measured
sent: 20404 orders + 19596 cancels in 20.0 s, warm-up included = 1999 commands/s
answered: 20404 of 20404 orders, 6634 trade reports, 0 refused
order until durable answer: n=15001 p50=3866.6us p95=16.8ms p99=32.0ms p99.9=50.3ms max=59.9ms
exchange_commands_total 81648
exchange_journal_batches_total 18093
exchange_matching_seconds{quantile="0.5"} 7.679E-6
exchange_matching_seconds{quantile="0.95"} 1.51551E-4
exchange_matching_seconds{quantile="0.99"} 6.71743E-4
exchange_matching_seconds{quantile="0.999"} 0.005505023
exchange_journal_force_seconds{quantile="0.5"} 0.001310719
exchange_journal_force_seconds{quantile="0.95"} 0.003932159
exchange_journal_force_seconds{quantile="0.99"} 0.008912895
exchange_journal_force_seconds{quantile="0.999"} 0.020971519
exchange_order_seconds{quantile="0.5"} 0.004718591
exchange_order_seconds{quantile="0.95"} 0.026214399
exchange_order_seconds{quantile="0.99"} 0.055574527
exchange_order_seconds{quantile="0.999"} 0.109051903
=== C 20000 with the gateway running
plan: 20000 commands/s, 4 members, 5 s of warm-up, then 15 s measured
sent: 200420 orders + 199580 cancels in 20.0 s, warm-up included = 19994 commands/s
answered: 200420 of 200420 orders, 65388 trade reports, 0 refused
order until durable answer: n=149992 p50=15.5ms p95=620.8ms p99=838.9ms p99.9=866.3ms max=866.3ms
exchange_commands_total 482508
exchange_journal_batches_total 24009
=== D 20000 without the gateway
plan: 20000 commands/s, 4 members, 5 s of warm-up, then 15 s measured
sent: 200421 orders + 199579 cancels in 20.0 s, warm-up included = 19997 commands/s
answered: 200421 of 200421 orders, 65480 trade reports, 0 refused
order until durable answer: n=149994 p50=4718.6us p95=54.5ms p99=119.5ms p99.9=172.0ms max=178.0ms
exchange_commands_total 883370
exchange_journal_batches_total 34405
=== E max without the gateway
plan: as fast as possible, 512 orders under way per member, 4 members, 5 s of warm-up, then 10 s measured
sent: 881160 orders + 878744 cancels in 15.0 s, warm-up included = 117047 commands/s
answered: 881160 of 881160 orders, 212495 trade reports, 0 refused
order until durable answer: n=694515 p50=18.9ms p95=54.5ms p99=119.5ms p99.9=180.4ms max=187.8ms
exchange_commands_total 2645710
exchange_journal_batches_total 37943
```

Two later runs as fast as possible without the gateway: 217,989 and 214,895 commands a second.

## Starting without a snapshot

The snapshots of the standby were deleted and the node was started again. It replayed 2,645,710 commands in 5,321 ms, about 497,000 a second, and was in sync with the primary again. A node whose digest differs is stopped, so this also says that the replay gave the same state.

## Takeover

The primary is killed with signal 9 and an order is sent at the same moment. Time until that order was confirmed, in six smoke tests and one demo: 3,072, 2,166, 3,158, 3,070, 2,199, 3,112 and 1,474 ms. Every confirmed order was still there.

## The history catches up

| Events missed | Time | Events a second |
|---|---|---|
| 1,817,073 | 60 s | 30,170 |
| 5.4 million, in a later run, timed by hand | about 95 s | about 55,000 |

The gateway has 384 MB. With a heap of 60 percent of that it was ended by the system while it read 5 million missed events; with 45 percent it reached 288 MB and finished. With a heap of only 80 MB it read 5.9 million events too, and 26 MB were left after a full collection: nothing piles up.

## The core alone

`./run.sh bench`, one million commands, best of six rounds, no disk and no network:

```
                                                 commands/s  ns each      p50      p99    p99.9   bytes each
flat arrays, one thread                           6,265,918      160
JDK collections, one thread                       1,152,401      868
flat arrays, ring, 1 writer + 1 engine thread     5,305,536      188
flat arrays, ring, 4 writers + 1 engine thread    3,335,552      300
flat arrays, one lock, 1 thread                   5,550,908      180
flat arrays, one lock, 4 threads                  3,230,599      310
flat arrays, each command timed                   5,035,152      199      125      503      751          0.0
JDK collections, each command timed               1,092,728      915      423     2303     3519        374.2
```

The last columns are the median, the 99 and the 99.9 percent mark in nanoseconds, and the bytes allocated for each command.

What these numbers mean is in [document 14](../../design/14-capacity-and-performance.md).
