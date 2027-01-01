# Measured results

Machine: 8 cores, 8 GB of memory, macOS; Docker's virtual machine has 4 GB. The computer was not idle: other builds ran at the same time (load average {{LOADAVG}} when the load test began). A quiet
computer gives better numbers; the relations between the methods stay.

## The stack under load

Command: `./run.sh load`, which is `java tests/performance/Load.java`. Two navigation nodes with two processors each, fleet and traffic running beside them. Requests leave at a fixed rate, and a delay counts from the moment
a request should have left.

```
{{LOADTABLE}}
```

{{LOADTEXT}}

## The searches

Command: `./gradlew routingBench`. One thread, random trips, free roads. Three cities from the same generator.

```
{{BENCH}}
```

- Dijkstra's work grows with the area, so with the number of junctions. The hierarchies grow much more slowly.
- The customizable hierarchy pays for its flexibility with more junctions per question and more arcs in memory. Its renewal reads and writes millions of arcs in triangles.
- Tiles of one zoom level cost about the same for each city size, because a tile shows the same amount of street.

## Arrival times

Command: `./gradlew etaBench`. 2,376 trips in rush hours on the city of the stack, driven through the simulated true traffic. Mean error relative to the real time:

```
trip              count  free flow      usual     frozen      blend
up to 10 min        430      27.8%      10.8%       3.7%       3.8%
10 to 20 min       1072      32.7%       9.1%       6.4%       5.4%
20 to 30 min        752      36.2%       8.2%       8.0%       5.9%
over 30 min         122      44.1%      11.3%      10.5%       9.0%
blend error percentiles: p10 -8.4%, p50 0.9%, p90 8.9%
```

The traffic is simulated and measured on every road. Real cities are less regular and not measured everywhere, so expect larger errors there. The order of the models is the finding, not the numbers.

## Map matching

From the unit test `with_noise_the_series_is_judged_better_than_the_nearest_road`: 3,503 positions with 10 m noise, 91.6 % on the true road and direction; nearest road 43.5 %.
