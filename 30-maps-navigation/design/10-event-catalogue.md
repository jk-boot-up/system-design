# Events

All messages are bytes with a version in front (`app/shared/Wire.java`). A reader refuses an unknown version, counts it in `maps_messages_damaged_total` and goes on.

| Topic | Written by | Read by | Key | Content |
|---|---|---|---|---|
| `gps-positions` | Position endpoint | Matcher, group `maps-matcher` | Pseudonym, 8 bytes | version 1, vehicle 8, then per position: x 4, y 4, time 8 |
| `road-observations` | Matcher | Aggregator, group `maps-aggregator` | Region | version 1, edition 4, then per observation: vehicle 8, road 4, time 8, metres 4, milliseconds 4 |
| `region-speeds` | Aggregator | Every navigation node, no group | Region | version 1, region 1, time 8, edition, count 4, then per road: id 4, km/h 1, vehicles 1 |

## Why not JSON

A position as JSON takes about 60 bytes, here 16. At a million positions a second that is 60 or 16 MB/s, before replication. For the closures and arrivals, which are rare, the interface uses JSON.

## Guarantees

- `gps-positions`: at least once. A repeat is recognised by the time of the vehicle's newest position.
- `road-observations`: at least once. A repeat is recognised by vehicle, road and start time.
- `region-speeds`: whoever misses one needs only the next. An older report never replaces a newer one.

## Changing a message

Add a version, teach the readers both, roll them out, then let the writers use the new one. Reader and writer are in the same image, so one release brings the readers and a setting brings the writers.
